package dev.nexus.economy;

import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * NexusEconomy's balances. All accounts are held in memory and every change happens under one lock, so a balance
 * can never be read and written by two operations at once (no lost updates, no double spending), even when
 * another plugin calls Vault from an async thread. Changes are written to the database in batches shortly after
 * they happen and on shutdown, together with their history rows.
 */
public final class Ledger {

    /** Who/what caused a change, for the history. */
    public record Cause(String actor, String source, String note) {
        public static final Cause NONE = new Cause(null, null, null);

        public static Cause actor(String actor) {
            return new Cause(actor, null, null);
        }

        public static Cause source(String source) {
            return new Cause(null, source, null);
        }
    }

    private final Plugin plugin;
    private final AccountRepository repository;
    private final Object lock = new Object();
    private final Map<UUID, Account> accounts = new HashMap<>();
    private final Map<String, UUID> byName = new HashMap<>();
    private final Map<UUID, Account> dirty = new LinkedHashMap<>();
    private final List<Transaction> pendingRows = new ArrayList<>();
    private final ReentrantLock flushLock = new ReentrantLock();
    private final Map<UUID, Deque<long[]>> recentIncome = new HashMap<>();
    private volatile boolean flushScheduled;
    private volatile List<Account> top = List.of();
    private volatile long totalMoney;

    private volatile int decimals = 2;
    private volatile long startingBalance;
    private volatile long maxBalance;
    private volatile long saveDelayTicks = 20;
    private volatile long largeTransaction;
    private volatile long incomePerMinute;
    private volatile Set<String> topExcluded = Set.of();
    private volatile int topSize = 100;
    private volatile Consumer<String> alertSink = s -> { };

    public Ledger(Plugin plugin, AccountRepository repository) {
        this.plugin = plugin;
        this.repository = repository;
    }

    public void configure(EconomySettings s) {
        this.decimals = s.format().decimals();
        this.startingBalance = s.startingBalance();
        this.maxBalance = s.maxBalance();
        this.saveDelayTicks = s.saveDelayTicks();
        this.largeTransaction = s.largeTransactionAlert();
        this.incomePerMinute = s.incomePerMinuteAlert();
        this.topSize = s.baltopSize();
        Set<String> ex = new java.util.HashSet<>();
        s.baltopExclude().forEach(n -> ex.add(n.toLowerCase(Locale.ROOT)));
        this.topExcluded = Set.copyOf(ex);
    }

    public void alerts(Consumer<String> sink) {
        this.alertSink = sink == null ? s -> { } : sink;
    }

    public void load(Collection<Account> stored) {
        synchronized (lock) {
            accounts.clear();
            byName.clear();
            for (Account a : stored) {
                accounts.put(a.uuid(), a);
                byName.put(a.name().toLowerCase(Locale.ROOT), a.uuid());
            }
        }
        rebuildTop();
    }

    public int decimals() {
        return decimals;
    }

    public long startingBalance() {
        return startingBalance;
    }

    // ---- reads ----

    public boolean hasAccount(UUID uuid) {
        synchronized (lock) {
            return accounts.containsKey(uuid);
        }
    }

    public Optional<UUID> findByName(String name) {
        synchronized (lock) {
            return Optional.ofNullable(byName.get(name.toLowerCase(Locale.ROOT)));
        }
    }

    public long balance(UUID uuid) {
        synchronized (lock) {
            Account a = accounts.get(uuid);
            return a == null ? 0 : a.balance();
        }
    }

    public Optional<Account> account(UUID uuid) {
        synchronized (lock) {
            Account a = accounts.get(uuid);
            return a == null ? Optional.empty() : Optional.of(a.copy());
        }
    }

    public int accountCount() {
        synchronized (lock) {
            return accounts.size();
        }
    }

    public long totalMoney() {
        return totalMoney;
    }

    /** The ranking, richest first (rebuilt on a timer; see {@link #rebuildTop()}). */
    public List<Account> top() {
        return top;
    }

    /** 1-based rank in the current ranking, or 0 when not ranked. */
    public int rank(UUID uuid) {
        List<Account> t = top;
        for (int i = 0; i < t.size(); i++) {
            if (t.get(i).uuid().equals(uuid)) {
                return i + 1;
            }
        }
        return 0;
    }

    public void rebuildTop() {
        List<Account> all;
        long total = 0;
        synchronized (lock) {
            all = new ArrayList<>(accounts.size());
            for (Account a : accounts.values()) {
                total += a.balance();
                if (!topExcluded.contains(a.name().toLowerCase(Locale.ROOT))) {
                    all.add(a.copy());
                }
            }
        }
        all.sort(Comparator.comparingLong((Account a) -> a.balance()).reversed().thenComparing(a -> a.name()));
        top = List.copyOf(all.subList(0, Math.min(topSize, all.size())));
        totalMoney = total;
    }

    // ---- writes ----

    /** Creates the account with the starting balance if it doesn't exist; keeps the stored name up to date. */
    public Account ensure(UUID uuid, String name) {
        synchronized (lock) {
            Account a = accounts.get(uuid);
            long now = System.currentTimeMillis();
            if (a == null) {
                a = new Account(uuid, safeName(name, uuid), startingBalance, now, now);
                accounts.put(uuid, a);
                byName.put(a.name().toLowerCase(Locale.ROOT), uuid);
                markDirty(a);
                if (startingBalance > 0) {
                    row(a, TxType.START, startingBalance, null, null, Cause.NONE, now);
                }
            } else if (name != null && !name.equals(a.name())) {
                byName.remove(a.name().toLowerCase(Locale.ROOT));
                a.name(name);
                byName.put(name.toLowerCase(Locale.ROOT), uuid);
                markDirty(a);
            }
            return a.copy();
        }
    }

    public LedgerResult deposit(UUID uuid, String name, long units, TxType type, Cause cause) {
        units = Money.round(units, decimals);
        synchronized (lock) {
            Account a = accounts.get(uuid);
            if (a == null) {
                if (name == null) {
                    return LedgerResult.fail(LedgerResult.Reason.NO_ACCOUNT, units, 0);
                }
                a = accounts.get(ensure(uuid, name).uuid());
            }
            if (units < 0) {
                return LedgerResult.fail(LedgerResult.Reason.INVALID_AMOUNT, units, a.balance());
            }
            if (exceedsMax(a.balance(), units)) {
                return LedgerResult.fail(LedgerResult.Reason.MAX_BALANCE, units, a.balance());
            }
            long now = System.currentTimeMillis();
            a.balance(a.balance() + units, now);
            markDirty(a);
            row(a, type, units, null, null, cause, now);
            checkAlerts(a, units, type, now);
            return LedgerResult.ok(units, a.balance());
        }
    }

    public LedgerResult withdraw(UUID uuid, long units, TxType type, Cause cause) {
        units = Money.round(units, decimals);
        synchronized (lock) {
            Account a = accounts.get(uuid);
            if (a == null) {
                return LedgerResult.fail(LedgerResult.Reason.NO_ACCOUNT, units, 0);
            }
            if (units < 0) {
                return LedgerResult.fail(LedgerResult.Reason.INVALID_AMOUNT, units, a.balance());
            }
            if (a.balance() < units) {
                return LedgerResult.fail(LedgerResult.Reason.INSUFFICIENT_FUNDS, units, a.balance());
            }
            long now = System.currentTimeMillis();
            a.balance(a.balance() - units, now);
            markDirty(a);
            row(a, type, -units, null, null, cause, now);
            return LedgerResult.ok(units, a.balance());
        }
    }

    /** Sets a balance (admin set/reset, imports). */
    public LedgerResult set(UUID uuid, String name, long units, TxType type, Cause cause) {
        units = Money.round(units, decimals);
        synchronized (lock) {
            if (!accounts.containsKey(uuid)) {
                if (name == null) {
                    return LedgerResult.fail(LedgerResult.Reason.NO_ACCOUNT, units, 0);
                }
                ensure(uuid, name);
            }
            Account a = accounts.get(uuid);
            if (units < 0 || (maxBalance > 0 && units > maxBalance)) {
                return LedgerResult.fail(units < 0 ? LedgerResult.Reason.INVALID_AMOUNT : LedgerResult.Reason.MAX_BALANCE,
                        units, a.balance());
            }
            long now = System.currentTimeMillis();
            long delta = units - a.balance();
            a.balance(units, now);
            markDirty(a);
            row(a, type, delta, null, null, cause, now);
            if (delta > 0) {
                checkAlerts(a, delta, type, now);
            }
            return LedgerResult.ok(units, a.balance());
        }
    }

    /**
     * Moves money from one account to another in one step. {@code tax} units are taken from the amount and leave the
     * economy; the receiver gets {@code amount - tax}. Either everything happens or nothing does.
     */
    public LedgerResult transfer(UUID from, UUID to, String toName, long amount, long tax, Cause cause) {
        amount = Money.round(amount, decimals);
        tax = Math.max(0, Math.min(amount, Money.round(tax, decimals)));
        synchronized (lock) {
            Account sender = accounts.get(from);
            if (sender == null) {
                return LedgerResult.fail(LedgerResult.Reason.NO_ACCOUNT, amount, 0);
            }
            if (amount <= 0 || from.equals(to)) {
                return LedgerResult.fail(LedgerResult.Reason.INVALID_AMOUNT, amount, sender.balance());
            }
            Account receiver = accounts.get(to);
            if (receiver == null) {
                if (toName == null) {
                    return LedgerResult.fail(LedgerResult.Reason.NO_ACCOUNT, amount, sender.balance());
                }
                ensure(to, toName);
                receiver = accounts.get(to);
            }
            if (sender.balance() < amount) {
                return LedgerResult.fail(LedgerResult.Reason.INSUFFICIENT_FUNDS, amount, sender.balance());
            }
            long received = amount - tax;
            if (exceedsMax(receiver.balance(), received)) {
                return LedgerResult.fail(LedgerResult.Reason.MAX_BALANCE, amount, sender.balance());
            }
            long now = System.currentTimeMillis();
            sender.balance(sender.balance() - amount, now);
            receiver.balance(receiver.balance() + received, now);
            markDirty(sender);
            markDirty(receiver);
            row(sender, TxType.PAY_SENT, -(amount - tax), receiver.uuid(), receiver.name(), cause, now);
            if (tax > 0) {
                row(sender, TxType.PAY_TAX, -tax, receiver.uuid(), receiver.name(), cause, now);
            }
            row(receiver, TxType.PAY_RECEIVED, received, sender.uuid(), sender.name(), cause, now);
            checkAlerts(receiver, received, TxType.PAY_RECEIVED, now);
            return LedgerResult.ok(amount, sender.balance());
        }
    }

    /**
     * History row for a change made in another economy plugin (NexusEconomy not active): /pay and admin actions are
     * still logged here, the balance itself lives in the other plugin.
     */
    public void logExternal(UUID uuid, String name, TxType type, long amount, long balanceAfter, UUID other,
                            String otherName, Cause cause) {
        synchronized (lock) {
            pendingRows.add(new Transaction(0, System.currentTimeMillis(), uuid, safeName(name, uuid), type, amount,
                    balanceAfter, other, otherName, cause.actor(), cause.source(), cause.note()));
            scheduleFlush();
        }
    }

    private boolean exceedsMax(long balance, long add) {
        long limit = maxBalance > 0 ? Math.min(maxBalance, Money.MAX_UNITS) : Money.MAX_UNITS;
        return add > limit - balance;
    }

    private void row(Account a, TxType type, long amount, UUID other, String otherName, Cause cause, long now) {
        pendingRows.add(new Transaction(0, now, a.uuid(), a.name(), type, amount, a.balance(), other, otherName,
                cause.actor(), cause.source(), cause.note()));
    }

    private void markDirty(Account a) {
        dirty.put(a.uuid(), a);
        scheduleFlush();
    }

    private void checkAlerts(Account a, long received, TxType type, long now) {
        if (largeTransaction > 0 && received >= largeTransaction) {
            alertSink.accept(a.name() + " received " + Money.toDecimal(received).stripTrailingZeros().toPlainString()
                    + " (" + type.name() + ")");
        }
        if (incomePerMinute > 0) {
            Deque<long[]> window = recentIncome.computeIfAbsent(a.uuid(), k -> new ArrayDeque<>());
            window.addLast(new long[]{now, received});
            long sum = 0;
            while (!window.isEmpty() && window.peekFirst()[0] < now - 60_000) {
                window.pollFirst();
            }
            for (long[] e : window) {
                sum += e[1];
            }
            if (sum > incomePerMinute) {
                alertSink.accept(a.name() + " received " + Money.toDecimal(sum).stripTrailingZeros().toPlainString()
                        + " within one minute");
                window.clear();
            }
        }
    }

    /** Forgets the income window of a player who left (keeps memory bounded). */
    public void forgetIncome(UUID uuid) {
        synchronized (lock) {
            recentIncome.remove(uuid);
        }
    }

    // ---- persistence ----

    private void scheduleFlush() {
        if (flushScheduled || !plugin.isEnabled()) {
            return;
        }
        flushScheduled = true;
        plugin.getServer().getScheduler().runTaskLaterAsynchronously(plugin, () -> {
            flushScheduled = false;
            flush();
        }, Math.max(1, saveDelayTicks));
    }

    /** Writes pending changes now (blocking). Safe to call from any thread; only one write runs at a time. */
    public void flush() {
        flushLock.lock();
        try {
            List<Account> changed;
            List<Transaction> rows;
            synchronized (lock) {
                if (dirty.isEmpty() && pendingRows.isEmpty()) {
                    return;
                }
                changed = new ArrayList<>(dirty.size());
                dirty.values().forEach(a -> changed.add(a.copy()));
                rows = new ArrayList<>(pendingRows);
                dirty.clear();
                pendingRows.clear();
            }
            try {
                repository.write(changed, rows);
            } catch (SQLException | RuntimeException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not save " + changed.size() + " balances; retrying shortly.", e);
                synchronized (lock) {
                    for (Account a : changed) {
                        Account live = accounts.get(a.uuid());
                        if (live != null) {
                            dirty.putIfAbsent(live.uuid(), live);
                        }
                    }
                    pendingRows.addAll(0, rows);
                }
                if (plugin.isEnabled()) {
                    scheduleFlush();
                }
            }
        } finally {
            flushLock.unlock();
        }
    }

    /** True while changes are waiting to be written (tests, shutdown checks). */
    public boolean hasPendingWrites() {
        synchronized (lock) {
            return !dirty.isEmpty() || !pendingRows.isEmpty();
        }
    }

    private static String safeName(String name, UUID uuid) {
        if (name == null || name.isBlank()) {
            return uuid.toString().substring(0, 8);
        }
        return name.length() > 16 ? name.substring(0, 16) : name;
    }

    /**
     * The plugin that asked for a deposit/withdrawal through Vault or NexusCore, found by walking the call stack past
     * NexusEconomy, NexusCore and Vault. "unknown" when it can't be told.
     */
    public static String callerPlugin(Plugin self) {
        return StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE).walk(frames -> frames
                .map(StackWalker.StackFrame::getDeclaringClass)
                .map(Ledger::providingPlugin)
                .filter(p -> p != null && p != self && !p.getName().equals("NexusCore") && !p.getName().equals("Vault"))
                .map(Plugin::getName)
                .findFirst()
                .orElse("unknown"));
    }

    private static Plugin providingPlugin(Class<?> type) {
        try {
            return JavaPlugin.getProvidingPlugin(type);
        } catch (IllegalArgumentException | IllegalStateException e) {
            return null;
        }
    }
}
