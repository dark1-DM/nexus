package dev.nexus.bank;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.ledger.LedgerService.Leg;
import dev.nexus.core.ledger.MoneyJournal;
import dev.nexus.core.ledger.SystemAccounts;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.logging.Level;

/**
 * Bank accounts. The money of all accounts is held by one system account in the economy (the vault); each player's share is a row
 * in {@code bank_accounts}. Every move between a wallet and the vault goes through the {@link MoneyJournal}, so a crash can never
 * leave the vault and the rows disagreeing. Moves between two bank accounts are one database transaction.
 */
public final class BankService {

    public enum Result { OK, INVALID, TOO_SMALL, NO_WALLET_FUNDS, NO_BANK_FUNDS, CAP, BUSY, SELF, NOT_SAFE, FAILED, NO_ECONOMY }

    public record Reconciliation(long accountsCents, long vaultCents, long openIntents) {
        public boolean clean() {
            return accountsCents == vaultCents && openIntents == 0;
        }

        public long difference() {
            return vaultCents - accountsCents;
        }
    }

    /** The system account in the economy that holds the money of all bank accounts. */
    public static final UUID VAULT = UUID.nameUUIDFromBytes("nexus-bank-vault".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    static final String SCOPE = "bank";

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final BankStore store;
    private volatile BankSettings settings;
    private final Map<UUID, Long> cache = new ConcurrentHashMap<>();
    private final Map<UUID, Semaphore> busy = new ConcurrentHashMap<>();
    private volatile boolean ready;

    public BankService(Plugin plugin, NexusAPI nexus, BankStore store, BankSettings settings) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.settings = settings;
        register(nexus.journal());
    }

    public BankStore store() {
        return store;
    }

    public BankSettings settings() {
        return settings;
    }

    public void update(BankSettings s) {
        this.settings = s;
    }

    // ---- journal handlers ----

    private static String[] parts(MoneyJournal.Entry e) {
        return e.data().split("\\|", -1);
    }

    private void register(MoneyJournal journal) {
        journal.register(SCOPE, "deposit", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) throws SQLException {
                String[] p = parts(e);
                UUID id = UUID.fromString(p[0]);
                long cents = Long.parseLong(p[1]);
                long now = System.currentTimeMillis();
                store.settleReservation(c, id, cents, now); // the room was reserved before the money moved
                store.entry(c, id, "DEPOSIT", cents, "", "", now);
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                String[] p = parts(e);
                try {
                    nexus.database().transaction(c -> {
                        store.releaseReservation(c, UUID.fromString(p[0]), Long.parseLong(p[1]));
                        return null;
                    });
                } catch (SQLException ex) {
                    plugin.getLogger().log(Level.SEVERE, "Could not release the reserved room of a failed deposit for " + p[0], ex);
                }
            }
        });
        journal.register(SCOPE, "withdraw", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) throws SQLException {
                String[] p = parts(e);
                store.entry(c, UUID.fromString(p[0]), "WITHDRAW", -Long.parseLong(p[1]), "", "", System.currentTimeMillis());
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                String[] p = parts(e);
                refund(UUID.fromString(p[0]), Long.parseLong(p[1]));
            }
        });
        journal.register(SCOPE, "interest", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) throws SQLException {
                String[] p = parts(e);
                UUID id = UUID.fromString(p[0]);
                long cents = Long.parseLong(p[1]);
                long now = System.currentTimeMillis();
                store.add(c, id, cents, now);
                store.entry(c, id, "INTEREST", cents, "", "daily interest", now);
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                String[] p = parts(e);
                try {
                    nexus.database().transaction(c -> {
                        store.resetInterestDay(c, UUID.fromString(p[0]), Long.parseLong(p[2]));
                        return null;
                    });
                } catch (SQLException ex) {
                    plugin.getLogger().log(Level.WARNING, "Could not reset the interest day of " + p[0], ex);
                }
            }
        });
    }

    /** Gives back a withdrawal the economy refused (the bank row was debited before the money moved). */
    private void refund(UUID id, long cents) {
        try {
            nexus.database().transaction(c -> {
                long now = System.currentTimeMillis();
                store.add(c, id, cents, now);
                store.entry(c, id, "REFUND", cents, "", "withdrawal failed", now);
                return null;
            });
            cache.remove(id);
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not refund a failed withdrawal of " + cents + " cents to " + id, e);
        }
    }

    /**
     * Start-up work, blocking: makes sure the vault account exists with nothing in it (a new economy account would otherwise get the
     * starting balance), then settles intents left open by a crash. Returns how many were settled. The bank accepts money moves
     * once this has run.
     */
    public int recover() {
        provisionVault();
        int n = nexus.journal().recover(SCOPE);
        cache.clear();
        ready = nexus.economy().isAvailable();
        return n;
    }

    private void provisionVault() {
        try {
            SystemAccounts.provision(nexus, VAULT, SCOPE, "vault-provisioned", "bank vault");
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not prepare the bank vault account", e);
        }
    }

    public boolean ready() {
        return ready;
    }

    // ---- reading ----

    public long cached(UUID id) {
        return cache.getOrDefault(id, 0L);
    }

    public CompletableFuture<Long> balance(UUID id) {
        return store.balance(id).thenApply(v -> {
            cache.put(id, v);
            return v;
        });
    }

    public void forget(UUID id) {
        cache.remove(id);
        busy.remove(id);
    }

    // ---- writing ----

    private boolean safe() {
        return ready && (nexus.journal().durable() || !settings.requireAtomic());
    }

    private Semaphore gate(UUID id) {
        return busy.computeIfAbsent(id, k -> new Semaphore(1));
    }

    private static List<Leg> legs(UUID a, double amountFromA, UUID b) {
        return List.of(new Leg(a, -amountFromA), new Leg(b, amountFromA));
    }

    public CompletableFuture<Result> deposit(OfflinePlayer who, long cents) {
        UUID id = who.getUniqueId();
        if (cents < settings.minTransactionCents()) {
            return CompletableFuture.completedFuture(Result.TOO_SMALL);
        }
        if (!nexus.economy().isAvailable()) {
            return CompletableFuture.completedFuture(Result.NO_ECONOMY);
        }
        if (!safe()) {
            return CompletableFuture.completedFuture(Result.NOT_SAFE);
        }
        Semaphore g = gate(id);
        if (!g.tryAcquire()) {
            return CompletableFuture.completedFuture(Result.BUSY);
        }
        // the limit is checked where the room is reserved, in the same transaction that opens the journal intent
        long cap = settings.maxBalanceCents();
        return nexus.journal().run(SCOPE, "deposit", id + "|" + cents, "bank deposit", legs(id, cents / 100.0, VAULT),
                c -> store.reserve(c, id, cents, cap, System.currentTimeMillis())).thenApply(o -> {
            if (o.ok()) {
                return Result.OK;
            }
            if ("refused".equals(o.error())) {
                return Result.CAP;
            }
            return o.error() != null && o.error().toLowerCase().contains("insufficient") ? Result.NO_WALLET_FUNDS : Result.FAILED;
        }).whenComplete((r, t) -> {
            cache.remove(id);
            g.release();
        });
    }

    public CompletableFuture<Result> withdraw(OfflinePlayer who, long cents) {
        UUID id = who.getUniqueId();
        if (cents < settings.minTransactionCents()) {
            return CompletableFuture.completedFuture(Result.TOO_SMALL);
        }
        if (!nexus.economy().isAvailable()) {
            return CompletableFuture.completedFuture(Result.NO_ECONOMY);
        }
        if (!safe()) {
            return CompletableFuture.completedFuture(Result.NOT_SAFE);
        }
        Semaphore g = gate(id);
        if (!g.tryAcquire()) {
            return CompletableFuture.completedFuture(Result.BUSY);
        }
        return nexus.journal().run(SCOPE, "withdraw", id + "|" + cents, "bank withdrawal", legs(VAULT, cents / 100.0, id),
                c -> store.debit(c, id, cents, System.currentTimeMillis())).thenApply(o -> {
            if (o.ok()) {
                return Result.OK;
            }
            return "refused".equals(o.error()) ? Result.NO_BANK_FUNDS : Result.FAILED;
        }).whenComplete((r, t) -> {
            cache.remove(id);
            g.release();
        });
    }

    /** Moves money between two bank accounts (no wallet involved). */
    public CompletableFuture<Result> send(OfflinePlayer from, OfflinePlayer to, long cents) {
        UUID a = from.getUniqueId();
        UUID b = to.getUniqueId();
        if (a.equals(b)) {
            return CompletableFuture.completedFuture(Result.SELF);
        }
        if (cents < settings.minTransactionCents()) {
            return CompletableFuture.completedFuture(Result.TOO_SMALL);
        }
        Semaphore g = gate(a);
        if (!g.tryAcquire()) {
            return CompletableFuture.completedFuture(Result.BUSY);
        }
        // both the sender's funds and the receiver's limit are checked inside the transfer's own transaction
        return store.transfer(a, b, cents, settings.maxBalanceCents(), from.getName() == null ? a.toString() : from.getName(),
                to.getName() == null ? b.toString() : to.getName(), System.currentTimeMillis()).handle((ok, error) -> {
            if (error == null) {
                return Result.OK;
            }
            Throwable cause = error instanceof java.util.concurrent.CompletionException && error.getCause() != null ? error.getCause() : error;
            if (cause instanceof BankStore.Refused refused) {
                return refused.cap() ? Result.CAP : Result.NO_BANK_FUNDS;
            }
            plugin.getLogger().log(Level.WARNING, "Bank transfer failed", cause);
            return Result.FAILED;
        }).whenComplete((r, t) -> {
            cache.remove(a);
            cache.remove(b);
            g.release();
        });
    }

    /**
     * Moves money between two bank accounts by id (a business account has no player). {@code also} runs in the same database transaction:
     * if it throws, nothing moves. Returns OK, NO_BANK_FUNDS, CAP, TOO_SMALL, BUSY or FAILED.
     */
    public CompletableFuture<Result> transfer(UUID from, UUID to, String fromName, String toName, long cents, dev.nexus.core.database.SqlConsumer<Connection> also) {
        if (from.equals(to)) {
            return CompletableFuture.completedFuture(Result.SELF);
        }
        if (cents < settings.minTransactionCents()) {
            return CompletableFuture.completedFuture(Result.TOO_SMALL);
        }
        Semaphore g = gate(from);
        if (!g.tryAcquire()) {
            return CompletableFuture.completedFuture(Result.BUSY);
        }
        return store.transfer(from, to, cents, settings.maxBalanceCents(), fromName, toName, System.currentTimeMillis(), also).handle((ok, error) -> {
            if (error == null) {
                return Result.OK;
            }
            Throwable cause = error instanceof java.util.concurrent.CompletionException && error.getCause() != null ? error.getCause() : error;
            if (cause instanceof BankStore.Refused refused) {
                return refused.cap() ? Result.CAP : Result.NO_BANK_FUNDS;
            }
            return Result.FAILED;
        }).whenComplete((r, t) -> {
            cache.remove(from);
            cache.remove(to);
            g.release();
        });
    }

    // ---- interest ----

    static long today(long now) {
        return now / 86_400_000L;
    }

    /** What one day of interest would pay on a balance, caps included (0 when interest is off or the balance is too low). */
    public long projectedInterest(long balanceCents) {
        BankSettings s = settings;
        if (!s.interestEnabled() || s.dailyRate() <= 0 || balanceCents < s.interestMinBalanceCents()) {
            return 0;
        }
        long interest = Math.round(balanceCents * s.dailyRate());
        return nexus.economy().floorCents(s.maxInterestPerAccountCents() > 0 ? Math.min(interest, s.maxInterestPerAccountCents()) : interest);
    }

    /** Pays today's interest to every account that has not got it yet. Blocking; returns the cents paid. */
    public long payInterest(long now) {
        BankSettings s = settings;
        if (!s.interestEnabled() || s.dailyRate() <= 0 || !safe() || !nexus.economy().isAvailable()) {
            return 0;
        }
        long day = today(now);
        long dayStart = day * 86_400_000L;
        long paidToday;
        List<UUID> candidates;
        try {
            paidToday = store.interestPaidOn(dayStart, dayStart + 86_400_000L);
            candidates = store.interestCandidates(s.interestMinBalanceCents(), day).join();
        } catch (SQLException | RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Interest: could not read the accounts", e);
            return 0;
        }
        long total = 0;
        for (UUID id : candidates) {
            if (s.maxInterestTotalPerDayCents() > 0 && paidToday + total >= s.maxInterestTotalPerDayCents()) {
                break;
            }
            long bal = store.balance(id).join();
            long interest = Math.min(Math.round(bal * s.dailyRate()), s.maxInterestPerAccountCents() > 0 ? s.maxInterestPerAccountCents() : Long.MAX_VALUE);
            if (s.maxInterestTotalPerDayCents() > 0) {
                interest = Math.min(interest, s.maxInterestTotalPerDayCents() - paidToday - total);
            }
            interest = nexus.economy().floorCents(interest);
            if (interest <= 0) {
                continue;
            }
            long previous = day - 1;
            final long amount = interest;
            var out = nexus.journal().runNow(SCOPE, "interest", id + "|" + amount + "|" + previous, "bank interest", List.of(new Leg(VAULT, amount / 100.0)),
                    c -> store.claimInterestDay(c, id, day));
            if (out.ok()) {
                total += amount;
                cache.remove(id);
            }
        }
        return total;
    }

    // ---- reconciliation ----

    public Reconciliation reconcile() throws SQLException {
        nexus.ledger().sync(); // balances of accounts that are not cached are read from storage
        long sum = store.sumBlocking();
        long vault = Math.round(nexus.economy().getBalance(plugin.getServer().getOfflinePlayer(VAULT)) * 100);
        int open = nexus.journal().open(SCOPE).size();
        return new Reconciliation(sum, vault, open);
    }

    public List<UUID> openIntentOwners() throws SQLException {
        List<UUID> out = new ArrayList<>();
        for (var e : nexus.journal().open(SCOPE)) {
            out.add(UUID.fromString(e.data().split("\\|", -1)[0]));
        }
        return out;
    }

    public Player online(UUID id) {
        return plugin.getServer().getPlayer(id);
    }
}
