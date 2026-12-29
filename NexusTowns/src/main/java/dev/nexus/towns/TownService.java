package dev.nexus.towns;

import dev.nexus.core.ledger.SystemAccounts;
import dev.nexus.claims.Claim;
import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.ClaimResult;
import dev.nexus.claims.ClaimService;
import dev.nexus.claims.TrustLevel;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.ledger.LedgerService.Leg;
import dev.nexus.core.ledger.MoneyJournal;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.regex.Pattern;

/**
 * Towns as the governance layer over Claims. The town's claims are owned by the town id; this service tells Claims who may do what
 * there ({@link ClaimService.AccessProvider}). Treasury money sits on one system account in the economy, the per-town amounts are
 * books in the database. Every money move runs through the money journal.
 */
public final class TownService implements ClaimService.AccessProvider {

    public static final String SCOPE = "towns";
    public static final UUID TREASURY = UUID.nameUUIDFromBytes("nexus-towns-treasury".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]+");

    public record Invite(UUID town, String townName, long expiresAt) {
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final TownStore store;
    private final ClaimService claims;
    private volatile TownSettings settings;
    private volatile boolean ready;
    private final Map<UUID, Town> towns = new ConcurrentHashMap<>();
    private final Map<UUID, Town> byPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Invite> invites = new ConcurrentHashMap<>();
    private final java.util.Set<UUID> busy = ConcurrentHashMap.newKeySet();
    private final java.util.Set<java.util.function.Consumer<Town>> removedListeners = ConcurrentHashMap.newKeySet();

    public TownService(Plugin plugin, NexusAPI nexus, TownStore store, ClaimService claims, TownSettings settings) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.claims = claims;
        this.settings = settings;
        register(nexus.journal());
        claims.addAccessProvider(this);
    }

    public void close() {
        claims.removeAccessProvider(this);
        nexus.journal().unregister(SCOPE);
    }

    public TownStore store() {
        return store;
    }

    public TownSettings settings() {
        return settings;
    }

    public void update(TownSettings s) {
        this.settings = s;
    }

    public ClaimService claims() {
        return claims;
    }

    public boolean ready() {
        return ready;
    }

    /** Called when a town is gone (disband), so Alliances and others can forget it. */
    public void onRemoved(java.util.function.Consumer<Town> listener) {
        removedListeners.add(listener);
    }

    // ------------------------------------------------------------------ journal handlers

    private static String[] parts(MoneyJournal.Entry e) {
        return e.data().split("\\|", -1);
    }

    private void register(MoneyJournal j) {
        j.register(SCOPE, "create", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) throws SQLException {
                String[] p = parts(e);
                // id|name|mayor|mayorName|world|x|z
                long now = System.currentTimeMillis();
                if (TownStore.exec(c, "INSERT INTO " + store.towns + " (id, name, mayor, created, is_open, tax, treasury, home_world, home_x, home_z) VALUES (?, ?, ?, ?, 0, 0, 0, ?, ?, ?)",
                        p[0], p[1], p[2], now, p[4], Integer.parseInt(p[5]), Integer.parseInt(p[6])) != 1) {
                    throw new SQLException("town not created");
                }
                TownStore.exec(c, "INSERT INTO " + store.residents + " (player, town, name, role, joined) VALUES (?, ?, ?, 'MAYOR', ?)", p[2], p[0], p[3], now);
                store.log(c, UUID.fromString(p[0]), "CREATE", UUID.fromString(p[2]), 0);
            }
        });
        j.register(SCOPE, "deposit", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) throws SQLException {
                String[] p = parts(e);
                TownStore.exec(c, "UPDATE " + store.towns + " SET treasury = treasury + ? WHERE id = ?", Long.parseLong(p[2]), p[0]);
                store.log(c, UUID.fromString(p[0]), "DEPOSIT", UUID.fromString(p[1]), Long.parseLong(p[2]));
            }
        });
        // data: town|player|cents. The treasury book is debited before the money moves (guarded), given back if the move fails.
        for (String kind : new String[]{"withdraw", "spend"}) {
            j.register(SCOPE, kind, new MoneyJournal.Handler() {
                @Override
                public void commit(Connection c, MoneyJournal.Entry e) throws SQLException {
                    String[] p = parts(e);
                    store.log(c, UUID.fromString(p[0]), kind.equals("withdraw") ? "WITHDRAW" : "CLAIM", p[1].isEmpty() ? null : UUID.fromString(p[1]), -Long.parseLong(p[2]));
                }

                @Override
                public void rollback(MoneyJournal.Entry e) {
                    String[] p = parts(e);
                    sql("UPDATE " + store.towns + " SET treasury = treasury + ? WHERE id = ?", Long.parseLong(p[2]), p[0]);
                }
            });
        }
        // data: town|player|cents|period. A row per (town, period, player) is written before the money moves, so a second try cannot charge twice.
        j.register(SCOPE, "tax", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) throws SQLException {
                String[] p = parts(e);
                TownStore.exec(c, "UPDATE " + store.towns + " SET treasury = treasury + ? WHERE id = ?", Long.parseLong(p[2]), p[0]);
                store.log(c, UUID.fromString(p[0]), "TAX", UUID.fromString(p[1]), Long.parseLong(p[2]));
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                String[] p = parts(e);
                sql("DELETE FROM " + store.tax + " WHERE town = ? AND period = ? AND player = ?", p[0], Long.parseLong(p[3]), p[1]);
            }
        });
        // data: town|buyer|cents|pkey
        j.register(SCOPE, "plot", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) throws SQLException {
                String[] p = parts(e);
                TownStore.exec(c, "UPDATE " + store.towns + " SET treasury = treasury + ? WHERE id = ?", Long.parseLong(p[2]), p[0]);
                store.log(c, UUID.fromString(p[0]), "PLOT", UUID.fromString(p[1]), Long.parseLong(p[2]));
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                String[] p = parts(e);
                sql("UPDATE " + store.plots + " SET owner = NULL WHERE pkey = ? AND owner = ?", p[3], p[1]);
            }
        });
        // data: town|mayor|cents. Pays the treasury out to the mayor, then the town's rows go.
        j.register(SCOPE, "disband", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) throws SQLException {
                String[] p = parts(e);
                deleteRows(c, p[0]);
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                String[] p = parts(e);
                sql("UPDATE " + store.towns + " SET treasury = treasury + ? WHERE id = ?", Long.parseLong(p[2]), p[0]);
            }
        });
    }

    private void sql(String sql, Object... params) {
        try {
            store.db().update(sql, params);
        } catch (SQLException ex) {
            plugin.getLogger().log(Level.SEVERE, "Towns: could not run " + sql, ex);
        }
    }

    private void deleteRows(Connection c, String town) throws SQLException {
        TownStore.exec(c, "DELETE FROM " + store.towns + " WHERE id = ?", town);
        TownStore.exec(c, "DELETE FROM " + store.residents + " WHERE town = ?", town);
        TownStore.exec(c, "DELETE FROM " + store.plots + " WHERE town = ?", town);
        TownStore.exec(c, "DELETE FROM " + store.tax + " WHERE town = ?", town);
    }

    // ------------------------------------------------------------------ start-up

    /** {@link #settle()} and {@link #open()} in one blocking call. Main thread. Returns how many open moves were settled. */
    public int recover() {
        int n = settle();
        open();
        return n;
    }

    /**
     * Makes sure the treasury account exists with nothing in it and settles moves a crash left open. Only touches the database, so it may run
     * off the main thread. Blocking. Returns how many open moves were settled.
     */
    public int settle() {
        provisionTreasury();
        return nexus.journal().recover(SCOPE);
    }

    /** Loads the towns and opens them for money moves. Call after {@link #settle()}, on the main thread. */
    public void open() {
        try {
            load();
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Towns: could not load towns", e);
        }
        ready = nexus.economy().isAvailable();
    }

    private void provisionTreasury() {
        try {
            SystemAccounts.provision(nexus, TREASURY, SCOPE, "treasury-provisioned", "town treasury");
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not prepare the town treasury account", e);
        }
    }

    /**
     * Reads towns from the database into the live objects (existing Town objects are updated in place, so references stay valid). Main thread
     * only: players change these objects there, and a reload on another thread could write older rows over a change just made.
     */
    public void load() throws SQLException {
        if (!Bukkit.isPrimaryThread()) {
            throw new IllegalStateException("Towns must be loaded on the main thread");
        }
        // Rows are read only after the saves already made, or the cache would be set back to older values.
        Map<UUID, Town> read;
        long before;
        long startsBefore;
        boolean runningBefore;
        int attempt = 0;
        do {
            flushWrites();
            before = saved;
            startsBefore = moveStarts.get();
            runningBefore = !inFlight.isEmpty();
            read = new ConcurrentHashMap<>();
            store.load(read);
        } while (before != saved && ++attempt < 5); // a save was queued during the read: the rows may already be out of date
        Map<UUID, Town> fresh = read;
        // A money move that is still running has changed the cache but not (all of) the database yet: those values stay as they are.
        // Also counts a move that began, or was already running, while the rows were being read: those rows predate its result.
        boolean moving = runningBefore || startsBefore != moveStarts.get() || !inFlight.isEmpty();
        towns.keySet().removeIf(id -> !fresh.containsKey(id));
        for (Town f : fresh.values()) {
            Town cur = towns.get(f.id());
            if (cur == null) {
                towns.put(f.id(), f);
                continue;
            }
            if (moving) {
                continue;
            }
            cur.name(f.name());
            cur.mayor(f.mayor());
            cur.open(f.open());
            cur.taxCents(f.taxCents());
            cur.treasuryCents(f.treasuryCents());
            cur.home(f.homeWorld(), f.homeX(), f.homeZ());
            cur.residents().keySet().retainAll(f.residents().keySet());
            cur.residents().putAll(f.residents());
            cur.plots().keySet().retainAll(f.plots().keySet());
            cur.plots().putAll(f.plots());
        }
        byPlayer.clear();
        for (Town t : towns.values()) {
            for (UUID id : t.residents().keySet()) {
                byPlayer.put(id, t);
            }
        }
    }

    /** Claims the founding chunk of every town that has no claim left (the server stopped between founding and claiming). Main thread. */
    public int repairClaims() {
        int n = 0;
        for (Town t : towns.values()) {
            if (claims.claimsOf(t.id()).isEmpty() && !t.homeWorld().isEmpty()) {
                ClaimResult r = claims.claimFor(t.id(), t.name(), new ChunkPos(t.homeWorld(), t.homeX(), t.homeZ()));
                if (r == ClaimResult.CLAIMED || r == ClaimResult.EXTENDED) {
                    n++;
                }
            }
        }
        return n;
    }

    public boolean safe() {
        return ready && (nexus.journal().durable() || !settings.requireAtomic());
    }

    // ------------------------------------------------------------------ queries

    public Town town(UUID player) {
        return byPlayer.get(player);
    }

    public Town byId(UUID id) {
        return towns.get(id);
    }

    public Town byName(String name) {
        for (Town t : towns.values()) {
            if (t.name().equalsIgnoreCase(name)) {
                return t;
            }
        }
        return null;
    }

    public List<Town> all() {
        List<Town> out = new ArrayList<>(towns.values());
        out.sort(Comparator.comparing((Town t) -> t.residents().size()).reversed().thenComparing(Town::name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    public Town townAt(Location l) {
        Claim c = claims.claimAt(l);
        return c == null || c.owner() == null ? null : towns.get(c.owner());
    }

    public Town townAt(ChunkPos pos) {
        Claim c = claims.claimAt(pos);
        return c == null || c.owner() == null ? null : towns.get(c.owner());
    }

    public static String key(ChunkPos pos) {
        return pos.world() + ":" + pos.x() + ":" + pos.z();
    }

    public int chunkCount(Town t) {
        return claims.chunkCount(t.id());
    }

    public int chunkLimit(Town t) {
        return settings.baseChunks() + settings.chunksPerResident() * t.residents().size();
    }

    public Invite invite(UUID player) {
        Invite i = invites.get(player);
        if (i != null && i.expiresAt() < System.currentTimeMillis()) {
            invites.remove(player);
            return null;
        }
        return i;
    }

    public long chunkCostCents() {
        return nexus.economy().floorCents(settings.claimCostCents());
    }

    /** What the player may do in a town's claim. Outsiders get nothing; residents depend on role and plot. */
    @Override
    public TrustLevel levelAt(Claim claim, UUID player, ChunkPos chunk) {
        if (claim.owner() == null) {
            return null;
        }
        Town t = towns.get(claim.owner());
        if (t == null) {
            return null;
        }
        Town.Resident r = t.resident(player);
        if (r == null) {
            return null;
        }
        Town.Role role = r.role();
        if (role == Town.Role.MAYOR) {
            return TrustLevel.MANAGER;
        }
        if (chunk == null) {
            return role == Town.Role.ASSISTANT ? TrustLevel.BUILD : TrustLevel.ACCESS;
        }
        Town.Plot plot = t.plots().get(key(chunk));
        if (plot != null && plot.owner() != null) {
            return plot.owner().equals(player) || role == Town.Role.ASSISTANT ? TrustLevel.BUILD : TrustLevel.ACCESS;
        }
        return settings.residentsBuild() || role == Town.Role.ASSISTANT ? TrustLevel.BUILD : TrustLevel.CONTAINER;
    }

    // ------------------------------------------------------------------ helpers

    private void onMain(Runnable r) {
        if (Bukkit.isPrimaryThread()) {
            r.run();
        } else {
            plugin.getServer().getScheduler().runTask(plugin, r);
        }
    }

    private <T> CompletableFuture<T> done(T value) {
        return CompletableFuture.completedFuture(value);
    }

    private CompletableFuture<Result> guard(UUID who, java.util.function.Supplier<CompletableFuture<Result>> work) {
        if (!busy.add(who)) {
            return done(Result.BUSY);
        }
        try {
            return track(work.get().whenComplete((r, t) -> busy.remove(who)));
        } catch (RuntimeException e) {
            busy.remove(who);
            throw e;
        }
    }

    /** Tail of the chain of plain saves (residents, roles, plots, settings); they reach the database in the order they were made. */
    private CompletableFuture<Void> writes = CompletableFuture.completedFuture(null);
    /** Money moves that changed the cached treasury or plots and have not finished yet. */
    private final java.util.Set<CompletableFuture<?>> inFlight = ConcurrentHashMap.newKeySet();

    /** Counts the saves queued so far; a read of the database is only trusted when no save was queued while it ran. */
    private volatile long saved;

    private synchronized void async(String what, dev.nexus.core.database.SqlConsumer<Connection> work) {
        saved++;
        writes = writes.handle((v, t) -> (Void) null)
                .thenCompose(v -> store.db().runAsync(work))
                .exceptionally(e -> {
                    plugin.getLogger().log(Level.SEVERE, "Towns: could not save " + what, e);
                    return null;
                });
    }

    /** Starts {@code next} once every plain save queued so far has been written, without blocking the caller. */
    private <T> CompletableFuture<T> afterWrites(java.util.function.Supplier<CompletableFuture<T>> next) {
        CompletableFuture<Void> tail;
        synchronized (this) {
            tail = writes;
        }
        return tail.thenCompose(v -> next.get());
    }

    private final java.util.concurrent.atomic.AtomicLong moveStarts = new java.util.concurrent.atomic.AtomicLong();

    private <T> CompletableFuture<T> track(CompletableFuture<T> f) {
        moveStarts.incrementAndGet();
        inFlight.add(f);
        f.whenComplete((v, t) -> inFlight.remove(f));
        return f;
    }

    /** Waits until every plain save made so far has been written. Money moves are not waited for: their completion may need the main thread. */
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
            plugin.getLogger().warning("Towns: pending saves did not finish before a reload: " + e);
        }
    }

    private static Result failure(MoneyJournal.Outcome o, Result refused) {
        if (o.ok()) {
            return Result.OK;
        }
        if ("refused".equals(o.error())) {
            return refused;
        }
        return o.error() != null && o.error().toLowerCase(Locale.ROOT).contains("insufficient") ? Result.NO_FUNDS : Result.FAILED;
    }

    // ------------------------------------------------------------------ founding

    public CompletableFuture<Result> create(Player player, String name) {
        UUID who = player.getUniqueId();
        if (name == null || name.length() < settings.minName() || name.length() > settings.maxName() || !NAME.matcher(name).matches()) {
            return done(Result.INVALID_NAME);
        }
        if (byName(name) != null) {
            return done(Result.NAME_TAKEN);
        }
        if (byPlayer.containsKey(who)) {
            return done(Result.IN_TOWN);
        }
        ChunkPos pos = ChunkPos.of(player.getLocation());
        if (claims.claimAt(pos) != null) {
            return done(Result.CHUNK_TAKEN);
        }
        if (claims.settings().isWorldDisabled(pos.world())) {
            return done(Result.WORLD_DISABLED);
        }
        if (claims.externalOverlap(pos) != null) {
            return done(Result.PROTECTED_AREA);
        }
        long cost = settings.createCostCents();
        if (cost > 0 && !safe()) {
            return done(Result.NOT_SAFE);
        }
        UUID id = UUID.randomUUID();
        String data = id + "|" + name + "|" + who + "|" + player.getName() + "|" + pos.world() + "|" + pos.x() + "|" + pos.z();
        return guard(who, () -> {
            CompletableFuture<MoneyJournal.Outcome> run = cost > 0
                    ? nexus.journal().run(SCOPE, "create", data, "town founding", List.of(new Leg(who, -cost / 100.0)))
                    : CompletableFuture.supplyAsync(() -> createFree(data));
            CompletableFuture<Result> out = new CompletableFuture<>();
            run.whenComplete((o, t) -> {
                if (t != null || !o.ok()) {
                    out.complete(t != null ? Result.FAILED : failure(o, Result.FAILED));
                    return;
                }
                onMain(() -> {
                    try {
                        load();
                    } catch (SQLException e) {
                        out.complete(Result.FAILED);
                        return;
                    }
                    Town t2 = towns.get(id);
                    ClaimResult cr = claims.claimFor(id, name, pos);
                    // ALREADY_YOURS: repairClaims() saw the stored town first and claimed its chunk, which is what was wanted.
                    if (t2 == null || (cr != ClaimResult.CLAIMED && cr != ClaimResult.EXTENDED && cr != ClaimResult.ALREADY_YOURS)) {
                        // The claim could not be made after the town was stored: undo the founding.
                        if (t2 != null) {
                            removeTown(t2, true, cost, who);
                        }
                        out.complete(Result.CHUNK_TAKEN);
                        return;
                    }
                    Bukkit.getPluginManager().callEvent(new dev.nexus.towns.event.TownEvent(t2, true));
                    out.complete(Result.CREATED);
                });
            });
            return out;
        });
    }

    private MoneyJournal.Outcome createFree(String data) {
        try {
            store.db().transaction(c -> {
                String[] p = data.split("\\|", -1);
                long now = System.currentTimeMillis();
                TownStore.exec(c, "INSERT INTO " + store.towns + " (id, name, mayor, created, is_open, tax, treasury, home_world, home_x, home_z) VALUES (?, ?, ?, ?, 0, 0, 0, ?, ?, ?)",
                        p[0], p[1], p[2], now, p[4], Integer.parseInt(p[5]), Integer.parseInt(p[6]));
                TownStore.exec(c, "INSERT INTO " + store.residents + " (player, town, name, role, joined) VALUES (?, ?, ?, 'MAYOR', ?)", p[2], p[0], p[3], now);
                store.log(c, UUID.fromString(p[0]), "CREATE", UUID.fromString(p[2]), 0);
                return null;
            });
            return new MoneyJournal.Outcome(true, null, 0);
        } catch (SQLException e) {
            return new MoneyJournal.Outcome(false, "storage error", 0);
        }
    }

    /** Removes the town's rows and claims; with {@code refund} gives {@code cents} back to {@code to} (founding that could not be finished). */
    private void removeTown(Town t, boolean refund, long cents, UUID to) {
        claims.deleteAllFor(t.id());
        for (UUID id : t.residents().keySet()) {
            byPlayer.remove(id);
        }
        towns.remove(t.id());
        sql("DELETE FROM " + store.towns + " WHERE id = ?", t.id().toString());
        sql("DELETE FROM " + store.residents + " WHERE town = ?", t.id().toString());
        sql("DELETE FROM " + store.plots + " WHERE town = ?", t.id().toString());
        if (refund && cents > 0) {
            nexus.ledger().apply(null, "town founding refund", List.of(new Leg(to, cents / 100.0)));
        }
        for (var l : removedListeners) {
            l.accept(t);
        }
        Bukkit.getPluginManager().callEvent(new dev.nexus.towns.event.TownEvent(t, false));
    }

    // ------------------------------------------------------------------ membership

    public Result invitePlayer(Player actor, Player target) {
        Town t = byPlayer.get(actor.getUniqueId());
        if (t == null) {
            return Result.NOT_IN_TOWN;
        }
        if (!t.roleOf(actor.getUniqueId()).atLeast(Town.Role.ASSISTANT)) {
            return Result.NO_PERMISSION;
        }
        if (actor.equals(target)) {
            return Result.SELF;
        }
        if (byPlayer.containsKey(target.getUniqueId())) {
            return Result.IN_TOWN;
        }
        if (t.residents().size() >= settings.maxResidents()) {
            return Result.FULL;
        }
        invites.put(target.getUniqueId(), new Invite(t.id(), t.name(), System.currentTimeMillis() + settings.inviteMillis()));
        return Result.OK;
    }

    public Result join(Player player, String townName) {
        if (byPlayer.containsKey(player.getUniqueId())) {
            return Result.IN_TOWN;
        }
        Town t = townName == null ? null : byName(townName);
        Invite inv = invite(player.getUniqueId());
        if (t == null && inv != null) {
            t = towns.get(inv.town());
        }
        if (t == null) {
            return Result.NOT_INVITED;
        }
        boolean invited = inv != null && inv.town().equals(t.id());
        if (!invited && !t.open()) {
            return t.open() ? Result.NOT_INVITED : Result.CLOSED;
        }
        if (t.residents().size() >= settings.maxResidents()) {
            return Result.FULL;
        }
        invites.remove(player.getUniqueId());
        addResident(t, player.getUniqueId(), player.getName(), Town.Role.RESIDENT);
        return Result.OK;
    }

    private void addResident(Town t, UUID id, String name, Town.Role role) {
        long now = System.currentTimeMillis();
        Town.Resident r = new Town.Resident(id, name, role, now);
        t.residents().put(id, r);
        byPlayer.put(id, t);
        async("resident", c -> {
            TownStore.exec(c, "DELETE FROM " + store.residents + " WHERE player = ?", id.toString());
            TownStore.exec(c, "INSERT INTO " + store.residents + " (player, town, name, role, joined) VALUES (?, ?, ?, ?, ?)", id.toString(), t.id().toString(), name, role.name(), now);
        });
    }

    private void removeResident(Town t, UUID id) {
        t.residents().remove(id);
        byPlayer.remove(id);
        // plots they owned become free plots again
        for (Town.Plot p : List.copyOf(t.plots().values())) {
            if (id.equals(p.owner())) {
                t.plots().remove(p.key());
                async("plot", c -> TownStore.exec(c, "DELETE FROM " + store.plots + " WHERE pkey = ?", p.key()));
            }
        }
        async("resident", c -> TownStore.exec(c, "DELETE FROM " + store.residents + " WHERE player = ?", id.toString()));
    }

    public Result leave(Player player) {
        Town t = byPlayer.get(player.getUniqueId());
        if (t == null) {
            return Result.NOT_IN_TOWN;
        }
        if (t.mayor().equals(player.getUniqueId())) {
            return Result.MAYOR_CANNOT_LEAVE;
        }
        removeResident(t, player.getUniqueId());
        return Result.OK;
    }

    public Result kick(Player actor, UUID target) {
        Town t = byPlayer.get(actor.getUniqueId());
        if (t == null) {
            return Result.NOT_IN_TOWN;
        }
        Town.Resident r = t.resident(target);
        if (r == null) {
            return Result.NOT_A_RESIDENT;
        }
        Town.Role mine = t.roleOf(actor.getUniqueId());
        if (!mine.atLeast(Town.Role.ASSISTANT) || r.role().atLeast(mine)) {
            return Result.NO_PERMISSION;
        }
        removeResident(t, target);
        return Result.OK;
    }

    public Result setRole(Player actor, UUID target, Town.Role role) {
        Town t = byPlayer.get(actor.getUniqueId());
        if (t == null) {
            return Result.NOT_IN_TOWN;
        }
        if (!actor.getUniqueId().equals(t.mayor())) {
            return Result.NO_PERMISSION;
        }
        Town.Resident r = t.resident(target);
        if (r == null) {
            return Result.NOT_A_RESIDENT;
        }
        if (target.equals(actor.getUniqueId()) || role == Town.Role.MAYOR) {
            return Result.SELF;
        }
        r.role(role);
        async("role", c -> TownStore.exec(c, "UPDATE " + store.residents + " SET role = ? WHERE player = ?", role.name(), target.toString()));
        return Result.OK;
    }

    /** Hands the town to another resident; the old mayor becomes an assistant. */
    public Result transfer(Player actor, UUID target) {
        Town t = byPlayer.get(actor.getUniqueId());
        if (t == null) {
            return Result.NOT_IN_TOWN;
        }
        if (!actor.getUniqueId().equals(t.mayor())) {
            return Result.NO_PERMISSION;
        }
        Town.Resident r = t.resident(target);
        if (r == null) {
            return Result.NOT_A_RESIDENT;
        }
        if (target.equals(actor.getUniqueId())) {
            return Result.SELF;
        }
        t.resident(actor.getUniqueId()).role(Town.Role.ASSISTANT);
        r.role(Town.Role.MAYOR);
        t.mayor(target);
        async("mayor", c -> {
            TownStore.exec(c, "UPDATE " + store.residents + " SET role = 'ASSISTANT' WHERE player = ?", actor.getUniqueId().toString());
            TownStore.exec(c, "UPDATE " + store.residents + " SET role = 'MAYOR' WHERE player = ?", target.toString());
            TownStore.exec(c, "UPDATE " + store.towns + " SET mayor = ? WHERE id = ?", target.toString(), t.id().toString());
        });
        return Result.OK;
    }

    public Result setOpen(Player actor, boolean open) {
        Town t = byPlayer.get(actor.getUniqueId());
        if (t == null) {
            return Result.NOT_IN_TOWN;
        }
        if (!t.roleOf(actor.getUniqueId()).atLeast(Town.Role.ASSISTANT)) {
            return Result.NO_PERMISSION;
        }
        t.open(open);
        async("open", c -> TownStore.exec(c, "UPDATE " + store.towns + " SET is_open = ? WHERE id = ?", open ? 1 : 0, t.id().toString()));
        return Result.OK;
    }

    public Result setTax(Player actor, long cents) {
        Town t = byPlayer.get(actor.getUniqueId());
        if (t == null) {
            return Result.NOT_IN_TOWN;
        }
        if (!actor.getUniqueId().equals(t.mayor())) {
            return Result.NO_PERMISSION;
        }
        if (cents < 0 || !nexus.economy().holdsCents(cents)) {
            return Result.BAD_AMOUNT;
        }
        if (cents > settings.maxTaxCents()) {
            return Result.TAX_TOO_HIGH;
        }
        t.taxCents(cents);
        async("tax", c -> TownStore.exec(c, "UPDATE " + store.towns + " SET tax = ? WHERE id = ?", cents, t.id().toString()));
        return Result.OK;
    }

    public Result rename(Player actor, String name) {
        Town t = byPlayer.get(actor.getUniqueId());
        if (t == null) {
            return Result.NOT_IN_TOWN;
        }
        if (!actor.getUniqueId().equals(t.mayor())) {
            return Result.NO_PERMISSION;
        }
        if (name == null || name.length() < settings.minName() || name.length() > settings.maxName() || !NAME.matcher(name).matches()) {
            return Result.INVALID_NAME;
        }
        Town other = byName(name);
        if (other != null && other != t) {
            return Result.NAME_TAKEN;
        }
        t.name(name);
        async("name", c -> TownStore.exec(c, "UPDATE " + store.towns + " SET name = ? WHERE id = ?", name, t.id().toString()));
        return Result.OK;
    }

    // ------------------------------------------------------------------ disband

    public CompletableFuture<Result> disband(Player actor) {
        Town t = byPlayer.get(actor.getUniqueId());
        if (t == null) {
            return done(Result.NOT_IN_TOWN);
        }
        if (!actor.getUniqueId().equals(t.mayor())) {
            return done(Result.NO_PERMISSION);
        }
        return disbandTown(t);
    }

    /** Admin or mayor: pays the treasury to the mayor, removes rows and claims. */
    public CompletableFuture<Result> disbandTown(Town t) {
        long amount = t.treasuryCents();
        if (amount <= 0) {
            onMain(() -> removeTown(t, false, 0, null));
            sql("DELETE FROM " + store.tax + " WHERE town = ?", t.id().toString());
            return done(Result.OK);
        }
        if (!safe()) {
            return done(Result.NOT_SAFE);
        }
        UUID mayor = t.mayor();
        String data = t.id() + "|" + mayor + "|" + amount;
        return track(nexus.journal().run(SCOPE, "disband", data, "town disbanded", List.of(new Leg(TREASURY, -amount / 100.0), new Leg(mayor, amount / 100.0)),
                c -> TownStore.exec(c, "UPDATE " + store.towns + " SET treasury = 0 WHERE id = ? AND treasury = ?", t.id().toString(), amount) == 1).thenApply(o -> {
            if (!o.ok()) {
                return failure(o, Result.FAILED);
            }
            onMain(() -> removeTown(t, false, 0, null));
            return Result.OK;
        }));
    }

    // ------------------------------------------------------------------ claiming

    public Result claimChunk(Player actor) {
        Town t = byPlayer.get(actor.getUniqueId());
        if (t == null) {
            return Result.NOT_IN_TOWN;
        }
        if (!t.roleOf(actor.getUniqueId()).atLeast(Town.Role.ASSISTANT)) {
            return Result.NO_PERMISSION;
        }
        return claimResult(t, actor.getUniqueId(), ChunkPos.of(actor.getLocation()));
    }

    /** Claims {@code pos} for the town; the cost comes out of the treasury. Returns OK now, the payment settles in the background (undone if it fails). */
    private Result claimResult(Town t, UUID actor, ChunkPos pos) {
        Claim existing = claims.claimAt(pos);
        if (existing != null) {
            return existing.isOwnedBy(t.id()) ? Result.OK : Result.CHUNK_TAKEN;
        }
        if (chunkCount(t) >= chunkLimit(t)) {
            return Result.CHUNK_LIMIT;
        }
        if (settings.requireAdjacent() && claims.claimsOf(t.id()).stream().noneMatch(c -> c.chunks().stream().anyMatch(o -> o.isNextTo(pos)))) {
            return Result.NOT_ADJACENT;
        }
        long cost = nexus.economy().floorCents(settings.claimCostCents());
        if (cost > t.treasuryCents()) {
            return Result.NO_TREASURY_FUNDS;
        }
        if (cost > 0 && !safe()) {
            return Result.NOT_SAFE;
        }
        ClaimResult cr = claims.claimFor(t.id(), t.name(), pos);
        switch (cr) {
            case CLAIMED, EXTENDED -> {
            }
            case WORLD_DISABLED -> {
                return Result.WORLD_DISABLED;
            }
            case PROTECTED_AREA -> {
                return Result.PROTECTED_AREA;
            }
            default -> {
                return Result.CHUNK_TAKEN;
            }
        }
        if (cost > 0) {
            t.treasuryCents(t.treasuryCents() - cost);
            String data = t.id() + "|" + actor + "|" + cost;
            track(nexus.journal().run(SCOPE, "spend", data, "town claim", List.of(new Leg(TREASURY, -cost / 100.0)),
                    c -> TownStore.exec(c, "UPDATE " + store.towns + " SET treasury = treasury - ? WHERE id = ? AND treasury >= ?", cost, t.id().toString(), cost) == 1).thenAccept(o -> {
                if (!o.ok()) {
                    onMain(() -> {
                        claims.unclaimFor(t.id(), pos);
                        refresh(t);
                    });
                }
            }));
        }
        return Result.OK;
    }

    public Result unclaimChunk(Player actor) {
        Town t = byPlayer.get(actor.getUniqueId());
        if (t == null) {
            return Result.NOT_IN_TOWN;
        }
        if (!t.roleOf(actor.getUniqueId()).atLeast(Town.Role.ASSISTANT)) {
            return Result.NO_PERMISSION;
        }
        ChunkPos pos = ChunkPos.of(actor.getLocation());
        Claim c = claims.claimAt(pos);
        if (c == null || !c.isOwnedBy(t.id())) {
            return Result.NOT_TOWN_CHUNK;
        }
        if (chunkCount(t) <= 1) {
            return Result.LAST_CHUNK;
        }
        claims.unclaimFor(t.id(), pos);
        Town.Plot p = t.plots().remove(key(pos));
        if (p != null) {
            async("plot", conn -> TownStore.exec(conn, "DELETE FROM " + store.plots + " WHERE pkey = ?", p.key()));
        }
        return Result.OK;
    }

    // ------------------------------------------------------------------ plots

    private Town plotTown(Player actor, ChunkPos pos) {
        Town t = townAt(pos);
        return t;
    }

    /** Puts the plot the player stands in on sale (mayor or assistant), price in cents; 0 takes it off sale. Not for plots somebody owns. */
    public Result setPlotPrice(Player actor, long cents) {
        ChunkPos pos = ChunkPos.of(actor.getLocation());
        Town t = plotTown(actor, pos);
        if (t == null) {
            return Result.NOT_TOWN_CHUNK;
        }
        if (!t.roleOf(actor.getUniqueId() ).atLeast(Town.Role.ASSISTANT) && t.resident(actor.getUniqueId()) == null) {
            return Result.NO_PERMISSION;
        }
        if (t.resident(actor.getUniqueId()) == null || !t.roleOf(actor.getUniqueId()).atLeast(Town.Role.ASSISTANT)) {
            return Result.NO_PERMISSION;
        }
        if (cents != 0 && (cents < settings.minPlotPriceCents() || cents > settings.maxPlotPriceCents() || !nexus.economy().holdsCents(cents))) {
            return Result.BAD_AMOUNT;
        }
        String k = key(pos);
        Town.Plot cur = t.plots().get(k);
        if (cur != null && cur.owner() != null) {
            return Result.PLOT_OWNED;
        }
        if (cents == 0) {
            t.plots().remove(k);
            async("plot", c -> TownStore.exec(c, "DELETE FROM " + store.plots + " WHERE pkey = ?", k));
            return Result.OK;
        }
        t.plots().put(k, new Town.Plot(k, null, cents));
        async("plot", c -> {
            TownStore.exec(c, "DELETE FROM " + store.plots + " WHERE pkey = ?", k);
            TownStore.exec(c, "INSERT INTO " + store.plots + " (pkey, town, owner, price) VALUES (?, ?, NULL, ?)", k, t.id().toString(), cents);
        });
        return Result.OK;
    }

    /** A resident buys the plot they stand in; the price goes to the treasury. */
    public CompletableFuture<Result> buyPlot(Player buyer) {
        ChunkPos pos = ChunkPos.of(buyer.getLocation());
        Town t = townAt(pos);
        if (t == null) {
            return done(Result.NOT_TOWN_CHUNK);
        }
        if (t.resident(buyer.getUniqueId()) == null) {
            return done(Result.NOT_A_RESIDENT);
        }
        String k = key(pos);
        Town.Plot plot = t.plots().get(k);
        if (plot == null || plot.priceCents() <= 0) {
            return done(Result.PLOT_NOT_FOR_SALE);
        }
        if (plot.owner() != null) {
            return done(Result.PLOT_OWNED);
        }
        if (!safe()) {
            return done(Result.NOT_SAFE);
        }
        long price = plot.priceCents();
        UUID who = buyer.getUniqueId();
        String data = t.id() + "|" + who + "|" + price + "|" + k;
        // The sale row (written by setPlotPrice) must be in the database before the conditional update below looks for it.
        return guard(who, () -> afterWrites(() -> nexus.journal().run(SCOPE, "plot", data, "town plot", List.of(new Leg(who, -price / 100.0), new Leg(TREASURY, price / 100.0)),
                c -> TownStore.exec(c, "UPDATE " + store.plots + " SET owner = ? WHERE pkey = ? AND owner IS NULL AND price = ?", who.toString(), k, price) == 1)).thenApply(o -> {
            if (!o.ok()) {
                return failure(o, Result.PLOT_OWNED);
            }
            t.plots().put(k, new Town.Plot(k, who, price));
            t.treasuryCents(t.treasuryCents() + price);
            return Result.OK;
        }));
    }

    /** The owner gives the plot back (no refund). */
    public Result sellPlot(Player owner) {
        ChunkPos pos = ChunkPos.of(owner.getLocation());
        Town t = townAt(pos);
        if (t == null) {
            return Result.NOT_TOWN_CHUNK;
        }
        String k = key(pos);
        Town.Plot p = t.plots().get(k);
        if (p == null || !owner.getUniqueId().equals(p.owner())) {
            return Result.NOT_PLOT_OWNER;
        }
        t.plots().remove(k);
        async("plot", c -> TownStore.exec(c, "DELETE FROM " + store.plots + " WHERE pkey = ?", k));
        return Result.OK;
    }

    /** Mayor or assistant gives the plot they stand in to a resident for free (or takes it back with a null target). */
    public Result assignPlot(Player actor, UUID target) {
        ChunkPos pos = ChunkPos.of(actor.getLocation());
        Town t = townAt(pos);
        if (t == null) {
            return Result.NOT_TOWN_CHUNK;
        }
        Town.Role role = t.roleOf(actor.getUniqueId());
        if (role == null || !role.atLeast(Town.Role.ASSISTANT)) {
            return Result.NO_PERMISSION;
        }
        String k = key(pos);
        if (target == null) {
            t.plots().remove(k);
            async("plot", c -> TownStore.exec(c, "DELETE FROM " + store.plots + " WHERE pkey = ?", k));
            return Result.OK;
        }
        if (t.resident(target) == null) {
            return Result.NOT_A_RESIDENT;
        }
        t.plots().put(k, new Town.Plot(k, target, 0));
        async("plot", c -> {
            TownStore.exec(c, "DELETE FROM " + store.plots + " WHERE pkey = ?", k);
            TownStore.exec(c, "INSERT INTO " + store.plots + " (pkey, town, owner, price) VALUES (?, ?, ?, 0)", k, t.id().toString(), target.toString());
        });
        return Result.OK;
    }

    // ------------------------------------------------------------------ treasury

    public CompletableFuture<Result> deposit(Player player, long cents) {
        Town t = byPlayer.get(player.getUniqueId());
        if (t == null) {
            return done(Result.NOT_IN_TOWN);
        }
        if (cents <= 0) {
            return done(Result.BAD_AMOUNT);
        }
        if (!safe()) {
            return done(Result.NOT_SAFE);
        }
        UUID who = player.getUniqueId();
        return guard(who, () -> nexus.journal().run(SCOPE, "deposit", t.id() + "|" + who + "|" + cents, "town deposit",
                List.of(new Leg(who, -cents / 100.0), new Leg(TREASURY, cents / 100.0))).thenApply(o -> {
            if (o.ok()) {
                t.treasuryCents(t.treasuryCents() + cents);
            }
            return failure(o, Result.FAILED);
        }));
    }

    /** Mayor only. */
    public CompletableFuture<Result> withdraw(Player player, long cents) {
        Town t = byPlayer.get(player.getUniqueId());
        if (t == null) {
            return done(Result.NOT_IN_TOWN);
        }
        if (!player.getUniqueId().equals(t.mayor())) {
            return done(Result.NO_PERMISSION);
        }
        if (cents <= 0) {
            return done(Result.BAD_AMOUNT);
        }
        if (!safe()) {
            return done(Result.NOT_SAFE);
        }
        UUID who = player.getUniqueId();
        return guard(who, () -> nexus.journal().run(SCOPE, "withdraw", t.id() + "|" + who + "|" + cents, "town withdrawal",
                List.of(new Leg(TREASURY, -cents / 100.0), new Leg(who, cents / 100.0)),
                c -> TownStore.exec(c, "UPDATE " + store.towns + " SET treasury = treasury - ? WHERE id = ? AND treasury >= ?", cents, t.id().toString(), cents) == 1).thenApply(o -> {
            if (o.ok()) {
                t.treasuryCents(Math.max(0, t.treasuryCents() - cents));
            }
            return failure(o, Result.NO_TREASURY_FUNDS);
        }));
    }

    /** Re-reads treasuries from the database (another server may have changed them). */
    public void refresh(Town only) {
        try {
            for (var e : store.treasuries().entrySet()) {
                Town t = towns.get(e.getKey());
                if (t != null && (only == null || only == t)) {
                    t.treasuryCents(e.getValue());
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Towns: could not refresh treasuries", e);
        }
    }

    // ------------------------------------------------------------------ tax

    public static long period(long now, long periodMillis) {
        return now / periodMillis;
    }

    /**
     * Collects this period's tax from every resident (not the mayor) who has not paid it. Safe to call on several servers and as often as
     * you like: the row for (town, period, player) is written together with the money intent, so nobody is charged twice. Blocking, call off the main thread.
     * Returns the number of payments made by this call.
     */
    public int collectTax(long now) {
        if (!safe()) {
            return 0;
        }
        long period = period(now, settings.taxPeriodMillis());
        int paid = 0;
        for (Town t : List.copyOf(towns.values())) {
            long tax = t.taxCents();
            if (tax <= 0) {
                continue;
            }
            for (Town.Resident r : List.copyOf(t.residents().values())) {
                if (r.role() == Town.Role.MAYOR || r.joinedAt() / settings.taxPeriodMillis() >= period) {
                    continue; // new residents pay from the next period
                }
                UUID id = r.id();
                String data = t.id() + "|" + id + "|" + tax + "|" + period;
                var o = nexus.journal().runNow(SCOPE, "tax", data, "town tax", List.of(new Leg(id, -tax / 100.0), new Leg(TREASURY, tax / 100.0)), c -> {
                    try (var st = c.prepareStatement("SELECT 1 FROM " + store.tax + " WHERE town = ? AND period = ? AND player = ?")) {
                        st.setString(1, t.id().toString());
                        st.setLong(2, period);
                        st.setString(3, id.toString());
                        try (var rs = st.executeQuery()) {
                            if (rs.next()) {
                                return false;
                            }
                        }
                    }
                    try {
                        TownStore.exec(c, "INSERT INTO " + store.tax + " (town, period, player, cents) VALUES (?, ?, ?, ?)", t.id().toString(), period, id.toString(), tax);
                        return true;
                    } catch (SQLException e) {
                        return false; // another server wrote it first
                    }
                });
                if (o.ok()) {
                    paid++;
                }
            }
            kickDebtors(t, period);
        }
        refresh(null);
        return paid;
    }

    /** Residents who have paid nothing for the last N periods (and were there for all of them) lose their place. */
    private void kickDebtors(Town t, long period) {
        int k = settings.kickAfterMissed();
        long long0 = settings.taxPeriodMillis();
        if (t.taxCents() <= 0) {
            return;
        }
        for (Town.Resident r : List.copyOf(t.residents().values())) {
            if (r.role() == Town.Role.MAYOR || r.joinedAt() / long0 > period - k) {
                continue;
            }
            try {
                boolean any = !store.db().select("SELECT 1 FROM " + store.tax + " WHERE town = ? AND player = ? AND period > ?", rs -> 1, t.id().toString(), r.id().toString(), period - k).isEmpty();
                if (!any) {
                    onMain(() -> removeResident(t, r.id()));
                }
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Towns: could not check tax of " + r.name(), e);
            }
        }
    }

    // ------------------------------------------------------------------ audit

    /** Treasury books against the money on the treasury account, in cents. Sync the ledger first. */
    public record Reconciliation(long booksCents, long accountCents, long openIntents) {
        public boolean clean() {
            return booksCents == accountCents && openIntents == 0;
        }
    }

    public Reconciliation reconcile() throws SQLException {
        nexus.ledger().sync();
        long books = store.totalTreasury();
        long account = Math.round(nexus.economy().getBalance(plugin.getServer().getOfflinePlayer(TREASURY)) * 100.0);
        return new Reconciliation(books, account, nexus.journal().open(SCOPE).size());
    }
}
