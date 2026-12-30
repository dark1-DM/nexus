package dev.nexus.businesses;

import dev.nexus.bank.BankService;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.ledger.LedgerService.Leg;
import dev.nexus.core.ledger.MoneyJournal;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.regex.Pattern;

/**
 * Businesses: an owner, employees and payroll. A business keeps its money in a Bank account (the account whose id is the business id), so it has no
 * balances of its own. Payroll moves money between Bank accounts and writes the pay row in the same database transaction, so a period is paid at
 * most once per employee however many servers run it.
 */
public final class BusinessService {

    public static final String SCOPE = "businesses";
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_ ]+");

    public record Invite(UUID business, String businessName, long expiresAt) {
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final BusinessStore store;
    private final BankService bank;
    private volatile BusinessSettings settings;
    private final Map<UUID, Business> businesses = new ConcurrentHashMap<>();
    private final Map<UUID, Business> byPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Invite> invites = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> busy = ConcurrentHashMap.newKeySet();
    private volatile boolean ready;

    public BusinessService(Plugin plugin, NexusAPI nexus, BusinessStore store, BankService bank, BusinessSettings settings) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.bank = bank;
        this.settings = settings;
        nexus.journal().register(SCOPE, "create", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) throws SQLException {
                insertBusiness(c, e.data());
            }
        });
    }

    private void insertBusiness(Connection c, String data) throws SQLException {
        String[] p = data.split("\\|", -1); // id|name|owner|ownerName
        BusinessStore.exec(c, "INSERT INTO " + store.businesses + " (id, name, owner, owner_name, created, hiring, turnover) VALUES (?, ?, ?, ?, ?, 0, 0)",
                p[0], p[1], p[2], p[3], System.currentTimeMillis());
    }

    public void close() {
        nexus.journal().unregister(SCOPE);
    }

    public BusinessStore store() {
        return store;
    }

    public BusinessSettings settings() {
        return settings;
    }

    public void update(BusinessSettings s) {
        this.settings = s;
    }

    public BankService bank() {
        return bank;
    }

    /** True once the businesses have been read; until then nothing is known about who owns one or which names are taken. */
    private volatile boolean loaded;

    public boolean ready() {
        return ready;
    }

    public boolean safe() {
        return ready && (nexus.journal().durable() || !settings.requireAtomic());
    }

    /** {@link #settle()} and {@link #open()} in one blocking call. Main thread. Returns how many open foundings were settled. */
    public int recover() {
        int n = settle();
        open();
        return n;
    }

    /** Settles founding fees a crash left open. Only touches the database, so it may run off the main thread. Blocking. */
    public int settle() {
        return nexus.journal().recover(SCOPE);
    }

    /** Loads the businesses and opens them for money moves. Call after {@link #settle()}, on the main thread. */
    public void open() {
        try {
            load();
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Businesses: could not load", e);
        }
        ready = nexus.economy().isAvailable();
    }

    /**
     * Reads from the database into the live objects (existing objects are updated in place). Waits for queued saves first. Main thread only:
     * players change these objects there, and a reload on another thread could write older rows over a change just made.
     */
    public void load() throws SQLException {
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("Businesses must be loaded on the main thread");
        }
        // A join, firing or raise whose write is still queued would otherwise be undone by the rows read here.
        Map<UUID, Business> read;
        long before;
        int attempt = 0;
        do {
            flushWrites();
            before = saved;
            read = new ConcurrentHashMap<>();
            store.load(read);
        } while (before != saved && ++attempt < 5); // a save was queued during the read: the rows may already be out of date
        Map<UUID, Business> fresh = read;
        businesses.keySet().removeIf(id -> !fresh.containsKey(id));
        for (Business f : fresh.values()) {
            Business cur = businesses.get(f.id());
            if (cur == null) {
                businesses.put(f.id(), f);
                continue;
            }
            cur.name(f.name());
            cur.owner(f.owner(), f.ownerName());
            cur.hiring(f.hiring());
            cur.turnoverCents(f.turnoverCents());
            cur.employees().keySet().retainAll(f.employees().keySet());
            cur.employees().putAll(f.employees());
        }
        byPlayer.clear();
        for (Business b : businesses.values()) {
            byPlayer.put(b.owner(), b);
            for (UUID id : b.employees().keySet()) {
                byPlayer.put(id, b);
            }
        }
        loaded = true;
    }

    // ------------------------------------------------------------------ queries

    public Business of(UUID player) {
        return byPlayer.get(player);
    }

    public Business byId(UUID id) {
        return businesses.get(id);
    }

    public Business byName(String name) {
        for (Business b : businesses.values()) {
            if (b.name().equalsIgnoreCase(name)) {
                return b;
            }
        }
        return null;
    }

    public List<Business> all() {
        List<Business> out = new ArrayList<>(businesses.values());
        out.sort(Comparator.comparing((Business b) -> b.employees().size()).reversed().thenComparing(Business::name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    public Invite invite(UUID player) {
        Invite i = invites.get(player);
        if (i != null && i.expiresAt() < System.currentTimeMillis()) {
            invites.remove(player);
            return null;
        }
        return i;
    }

    public CompletableFuture<Long> balance(Business b) {
        return bank.balance(b.id());
    }

    /** Tail of the chain of membership and salary writes; they run one after the other, in the order they were made. */
    private CompletableFuture<Void> writes = CompletableFuture.completedFuture(null);

    /** Counts the saves queued so far; a read of the database is only trusted when no save was queued while it ran. */
    private volatile long saved;

    private synchronized void async(String what, dev.nexus.core.database.SqlConsumer<Connection> work) {
        saved++;
        writes = writes.handle((v, t) -> (Void) null)
                .thenCompose(v -> store.db().runAsync(work))
                .exceptionally(e -> {
                    plugin.getLogger().log(Level.SEVERE, "Businesses: could not save " + what, e);
                    return null;
                });
    }

    /** Waits until every write made so far has reached the database. */
    private void flushWrites() {
        CompletableFuture<Void> tail;
        synchronized (this) {
            tail = writes;
        }
        try {
            tail.get(10, java.util.concurrent.TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            plugin.getLogger().warning("Businesses: pending saves did not finish before a reload: " + e);
        }
    }

    private void onMain(Runnable r) {
        if (Bukkit.isPrimaryThread()) {
            r.run();
        } else {
            plugin.getServer().getScheduler().runTask(plugin, r);
        }
    }

    private static <T> CompletableFuture<T> done(T v) {
        return CompletableFuture.completedFuture(v);
    }

    // ------------------------------------------------------------------ founding and members

    public CompletableFuture<Result> create(Player player, String name) {
        UUID who = player.getUniqueId();
        String n = name == null ? "" : name.trim();
        if (n.length() < settings.minName() || n.length() > settings.maxName() || !NAME.matcher(n).matches()) {
            return done(Result.INVALID_NAME);
        }
        if (!loaded) {
            return done(Result.LOADING);
        }
        if (byName(n) != null) {
            return done(Result.NAME_TAKEN);
        }
        if (byPlayer.containsKey(who)) {
            return done(Result.IN_BUSINESS);
        }
        long cost = settings.createCostCents();
        if (cost > 0 && !safe()) {
            return done(Result.NOT_SAFE);
        }
        if (!busy.add(who)) {
            return done(Result.BUSY);
        }
        UUID id = UUID.randomUUID();
        String data = id + "|" + n + "|" + who + "|" + player.getName();
        CompletableFuture<MoneyJournal.Outcome> run = cost > 0
                ? nexus.journal().run(SCOPE, "create", data, "business founding", List.of(new Leg(who, -cost / 100.0)))
                : CompletableFuture.supplyAsync(() -> {
                    try {
                        store.db().transaction(c -> {
                            insertBusiness(c, data);
                            return null;
                        });
                        return new MoneyJournal.Outcome(true, null, 0);
                    } catch (SQLException e) {
                        return new MoneyJournal.Outcome(false, "storage error", 0);
                    }
                });
        CompletableFuture<Result> out = new CompletableFuture<>();
        run.whenComplete((o, t) -> {
            busy.remove(who);
            if (t != null || !o.ok()) {
                out.complete(t != null ? Result.FAILED : o.error() != null && o.error().toLowerCase().contains("insufficient") ? Result.NO_FUNDS : Result.FAILED);
                return;
            }
            onMain(() -> {
                try {
                    load();
                    out.complete(Result.CREATED);
                } catch (SQLException e) {
                    out.complete(Result.FAILED);
                }
            });
        });
        return out;
    }

    public Result invitePlayer(Player actor, Player target) {
        Business b = byPlayer.get(actor.getUniqueId());
        if (b == null) {
            return Result.NOT_IN_BUSINESS;
        }
        if (!b.owner().equals(actor.getUniqueId())) {
            return Result.NO_PERMISSION;
        }
        if (actor.equals(target)) {
            return Result.SELF;
        }
        if (byPlayer.containsKey(target.getUniqueId())) {
            return Result.IN_BUSINESS;
        }
        if (b.employees().size() >= settings.maxEmployees()) {
            return Result.FULL;
        }
        invites.put(target.getUniqueId(), new Invite(b.id(), b.name(), System.currentTimeMillis() + settings.inviteMillis()));
        return Result.OK;
    }

    public Result join(Player player, String businessName) {
        if (byPlayer.containsKey(player.getUniqueId())) {
            return Result.IN_BUSINESS;
        }
        Business b = businessName == null ? null : byName(businessName);
        Invite inv = invite(player.getUniqueId());
        if (b == null && inv != null) {
            b = businesses.get(inv.business());
        }
        if (b == null) {
            return Result.NOT_INVITED;
        }
        boolean invited = inv != null && inv.business().equals(b.id());
        if (!invited && !b.hiring()) {
            return Result.NOT_HIRING;
        }
        if (b.employees().size() >= settings.maxEmployees()) {
            return Result.FULL;
        }
        invites.remove(player.getUniqueId());
        Business.Employee e = new Business.Employee(player.getUniqueId(), player.getName(), 0, System.currentTimeMillis());
        b.employees().put(e.id(), e);
        byPlayer.put(e.id(), b);
        Business fb = b;
        async("employee", c -> {
            BusinessStore.exec(c, "DELETE FROM " + store.employees + " WHERE player = ?", e.id().toString());
            BusinessStore.exec(c, "INSERT INTO " + store.employees + " (player, business, name, salary, joined) VALUES (?, ?, ?, 0, ?)", e.id().toString(), fb.id().toString(), e.name(), e.joinedAt());
        });
        return Result.OK;
    }

    private void removeEmployee(Business b, UUID id) {
        b.employees().remove(id);
        byPlayer.remove(id);
        async("employee", c -> BusinessStore.exec(c, "DELETE FROM " + store.employees + " WHERE player = ?", id.toString()));
    }

    public Result leave(Player player) {
        Business b = byPlayer.get(player.getUniqueId());
        if (b == null) {
            return Result.NOT_IN_BUSINESS;
        }
        if (b.owner().equals(player.getUniqueId())) {
            return Result.OWNER_CANNOT_LEAVE;
        }
        removeEmployee(b, player.getUniqueId());
        return Result.OK;
    }

    public Result fire(Player owner, UUID target) {
        Business b = byPlayer.get(owner.getUniqueId());
        if (b == null) {
            return Result.NOT_IN_BUSINESS;
        }
        if (!b.owner().equals(owner.getUniqueId())) {
            return Result.NO_PERMISSION;
        }
        if (b.employees().get(target) == null) {
            return Result.NOT_AN_EMPLOYEE;
        }
        removeEmployee(b, target);
        return Result.OK;
    }

    public Result setSalary(Player owner, UUID target, long cents) {
        Business b = byPlayer.get(owner.getUniqueId());
        if (b == null) {
            return Result.NOT_IN_BUSINESS;
        }
        if (!b.owner().equals(owner.getUniqueId())) {
            return Result.NO_PERMISSION;
        }
        Business.Employee e = b.employees().get(target);
        if (e == null) {
            return Result.NOT_AN_EMPLOYEE;
        }
        if (cents < 0) {
            return Result.BAD_AMOUNT;
        }
        if (cents > settings.maxSalaryCents()) {
            return Result.SALARY_TOO_HIGH;
        }
        e.salaryCents(cents);
        async("salary", c -> BusinessStore.exec(c, "UPDATE " + store.employees + " SET salary = ? WHERE player = ?", cents, target.toString()));
        return Result.OK;
    }

    public Result setHiring(Player owner, boolean hiring) {
        Business b = byPlayer.get(owner.getUniqueId());
        if (b == null) {
            return Result.NOT_IN_BUSINESS;
        }
        if (!b.owner().equals(owner.getUniqueId())) {
            return Result.NO_PERMISSION;
        }
        b.hiring(hiring);
        async("hiring", c -> BusinessStore.exec(c, "UPDATE " + store.businesses + " SET hiring = ? WHERE id = ?", hiring ? 1 : 0, b.id().toString()));
        return Result.OK;
    }

    public Result rename(Player owner, String name) {
        Business b = byPlayer.get(owner.getUniqueId());
        if (b == null) {
            return Result.NOT_IN_BUSINESS;
        }
        if (!b.owner().equals(owner.getUniqueId())) {
            return Result.NO_PERMISSION;
        }
        String n = name == null ? "" : name.trim();
        if (n.length() < settings.minName() || n.length() > settings.maxName() || !NAME.matcher(n).matches()) {
            return Result.INVALID_NAME;
        }
        Business other = byName(n);
        if (other != null && other != b) {
            return Result.NAME_TAKEN;
        }
        b.name(n);
        async("name", c -> BusinessStore.exec(c, "UPDATE " + store.businesses + " SET name = ? WHERE id = ?", n, b.id().toString()));
        return Result.OK;
    }

    // ------------------------------------------------------------------ money (Bank accounts)

    private static Result map(BankService.Result r, Result fundsResult) {
        return switch (r) {
            case OK -> Result.OK;
            case NO_BANK_FUNDS -> fundsResult;
            case CAP -> Result.BANK_CAP;
            case BUSY -> Result.BUSY;
            case TOO_SMALL, INVALID -> Result.BAD_AMOUNT;
            default -> Result.FAILED;
        };
    }

    /** Any member moves money from their own Bank balance into the business account. */
    public CompletableFuture<Result> fund(Player player, long cents) {
        Business b = byPlayer.get(player.getUniqueId());
        if (b == null) {
            return done(Result.NOT_IN_BUSINESS);
        }
        if (cents <= 0) {
            return done(Result.BAD_AMOUNT);
        }
        return bank.transfer(player.getUniqueId(), b.id(), player.getName(), b.name(), cents, null).thenApply(r -> map(r, Result.NO_FUNDS));
    }

    /** The owner moves money from the business account into their own Bank balance. */
    public CompletableFuture<Result> withdraw(Player owner, long cents) {
        Business b = byPlayer.get(owner.getUniqueId());
        if (b == null) {
            return done(Result.NOT_IN_BUSINESS);
        }
        if (!b.owner().equals(owner.getUniqueId())) {
            return done(Result.NO_PERMISSION);
        }
        if (cents <= 0) {
            return done(Result.BAD_AMOUNT);
        }
        return bank.transfer(b.id(), owner.getUniqueId(), b.name(), owner.getName(), cents, null).thenApply(r -> map(r, Result.NO_BUSINESS_FUNDS));
    }

    /** Ends the business: what is left in its account goes to the owner's Bank balance, in the same transaction that deletes the rows. */
    public CompletableFuture<Result> disband(Player owner) {
        Business b = byPlayer.get(owner.getUniqueId());
        if (b == null) {
            return done(Result.NOT_IN_BUSINESS);
        }
        if (!b.owner().equals(owner.getUniqueId())) {
            return done(Result.NO_PERMISSION);
        }
        return disbandBusiness(b);
    }

    public CompletableFuture<Result> disbandBusiness(Business b) {
        return bank.balance(b.id()).thenCompose(left -> {
            dev.nexus.core.database.SqlConsumer<Connection> rows = c -> {
                BusinessStore.exec(c, "DELETE FROM " + store.businesses + " WHERE id = ?", b.id().toString());
                BusinessStore.exec(c, "DELETE FROM " + store.employees + " WHERE business = ?", b.id().toString());
                BusinessStore.exec(c, "DELETE FROM " + store.pay + " WHERE business = ?", b.id().toString());
            };
            CompletableFuture<Result> moved = left > 0
                    ? bank.transfer(b.id(), b.owner(), b.name(), b.ownerName(), left, rows).thenApply(r -> map(r, Result.NO_BUSINESS_FUNDS))
                    : store.db().runAsync(c -> rows.accept(c)).thenApply(v -> Result.OK);
            return moved.thenApply(r -> {
                if (r == Result.OK) {
                    onMain(() -> {
                        for (UUID id : List.copyOf(b.employees().keySet())) {
                            byPlayer.remove(id);
                        }
                        byPlayer.remove(b.owner());
                        businesses.remove(b.id());
                    });
                }
                return r;
            });
        });
    }

    // ------------------------------------------------------------------ payroll

    public static long period(long now, long periodMillis) {
        return now / periodMillis;
    }

    /**
     * Pays this period's salaries. Each payment is one Bank transfer plus the pay row (business, period, employee) in the same transaction: a second
     * run, on this or another server, finds the row and moves nothing. An employee whose business cannot afford the salary is skipped and tried again
     * on the next run. Blocking, call off the main thread. Returns how many salaries this call paid.
     */
    public int runPayroll(long now) {
        long period = period(now, settings.payrollPeriodMillis());
        int paid = 0;
        for (Business b : List.copyOf(businesses.values())) {
            for (Business.Employee e : List.copyOf(b.employees().values())) {
                long salary = e.salaryCents();
                if (salary <= 0 || e.joinedAt() / settings.payrollPeriodMillis() >= period) {
                    continue; // new employees are paid from the next period
                }
                try {
                    if (store.wasPaid(b.id(), period, e.id())) {
                        continue;
                    }
                } catch (SQLException ex) {
                    continue;
                }
                BankService.Result r = bank.transfer(b.id(), e.id(), b.name(), e.name(), salary, c ->
                        BusinessStore.exec(c, "INSERT INTO " + store.pay + " (business, period, player, cents) VALUES (?, ?, ?, ?)", b.id().toString(), period, e.id().toString(), salary)).join();
                if (r == BankService.Result.OK) {
                    paid++;
                }
            }
        }
        return paid;
    }

    /** Adds to a business's turnover when one of its members sells something (called from deal events). */
    public void recordSale(UUID seller, long cents) {
        Business b = byPlayer.get(seller);
        if (b == null || cents <= 0) {
            return;
        }
        b.turnoverCents(b.turnoverCents() + cents);
        async("turnover", c -> BusinessStore.exec(c, "UPDATE " + store.businesses + " SET turnover = turnover + ? WHERE id = ?", cents, b.id().toString()));
    }
}
