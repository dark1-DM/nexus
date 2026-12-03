package dev.nexus.core.player;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import dev.nexus.core.event.NexusPlayerLoadedEvent;
import dev.nexus.core.integration.IntegrationService;
import dev.nexus.core.util.NexusLogger;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Loads, caches and saves {@link NexusPlayer} profiles, and offers a simple per-player key/value
 * store that any Nexus plugin can use for small values (namespaced per plugin).
 */
@dev.nexus.core.api.ApiStatus.Stable
public final class PlayerDataService implements Listener {

    private static final Pattern NAMESPACE = Pattern.compile("[a-z0-9_.-]{1,64}");
    private static final long PRELOAD_TTL_MS = 120_000;

    private final Plugin plugin;
    private final DatabaseService db;
    private final IntegrationService integrations;
    private final NexusLogger logger;
    private final Map<UUID, NexusPlayer> online = new ConcurrentHashMap<>();
    private final Map<UUID, Preloaded> preloaded = new ConcurrentHashMap<>();
    private final String players;
    private final String data;

    private record Preloaded(NexusPlayer profile, long at) {
    }

    public PlayerDataService(Plugin plugin, DatabaseService db, IntegrationService integrations, NexusLogger logger)
            throws SQLException {
        this.plugin = plugin;
        this.db = db;
        this.integrations = integrations;
        this.logger = logger;
        this.players = db.table("players");
        this.data = db.table("player_data");
        db.migrate("core", List.of(
                Migration.of(1, "player profiles and data store", db, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + players + " ("
                                + "uuid CHAR(36) NOT NULL PRIMARY KEY, "
                                + "name VARCHAR(16) NOT NULL, "
                                + "first_join BIGINT NOT NULL, "
                                + "last_seen BIGINT NOT NULL, "
                                + "playtime BIGINT NOT NULL DEFAULT 0, "
                                + "bedrock INT NOT NULL DEFAULT 0)",
                        "CREATE INDEX " + d.table("idx_players_name") + " ON " + players + " (name)",
                        "CREATE TABLE IF NOT EXISTS " + data + " ("
                                + "uuid CHAR(36) NOT NULL, "
                                + "namespace VARCHAR(64) NOT NULL, "
                                + "data_key VARCHAR(128) NOT NULL, "
                                + "data_value TEXT, "
                                + "PRIMARY KEY (uuid, namespace, data_key))")
                )));
    }

    // ---- lifecycle ----

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            return;
        }
        // Loaded in this player's database order: a quit save still queued (fast relog) is written first.
        UUID uuid = event.getUniqueId();
        String name = event.getName();
        try {
            NexusPlayer profile = db.forPlayer(uuid).queryAsync(c -> loadOrCreate(c, uuid, name))
                    .get(10, java.util.concurrent.TimeUnit.SECONDS);
            preloaded.put(uuid, new Preloaded(profile, System.currentTimeMillis()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            logger.error("Could not load player data for " + name + "; it will be retried on join.", e);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Preloaded pre = preloaded.remove(player.getUniqueId());
        if (pre != null) {
            activate(player, pre.profile());
            return;
        }
        // Not preloaded (e.g. NexusCore was enabled while the player was online): load off-thread.
        UUID uuid = player.getUniqueId();
        String name = player.getName();
        db.forPlayer(uuid).queryAsync(c -> loadOrCreate(c, uuid, name)).thenAccept(profile ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    Player stillOnline = plugin.getServer().getPlayer(uuid);
                    if (stillOnline != null) {
                        activate(stillOnline, profile);
                    }
                }));
    }

    private void activate(Player player, NexusPlayer profile) {
        long now = System.currentTimeMillis();
        profile.setName(player.getName());
        profile.setBedrock(integrations.isBedrock(player.getUniqueId()));
        profile.startSession(now);
        online.put(player.getUniqueId(), profile);
        logger.debug("Loaded profile for " + player.getName() + (profile.isNewPlayer() ? " (first join)" : ""));
        plugin.getServer().getPluginManager().callEvent(new NexusPlayerLoadedEvent(player, profile));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        NexusPlayer profile = online.remove(event.getPlayer().getUniqueId());
        if (profile == null) {
            return;
        }
        profile.checkpoint(System.currentTimeMillis(), false);
        PlayerRecord snapshot = snapshot(profile);
        UUID uuid = profile.uuid();
        db.forPlayer(uuid).runAsync(c -> save(c, snapshot));
    }

    /** Saves one online profile in the background (staggered autosave). Does nothing if the player went offline. */
    public CompletableFuture<Void> saveAsync(UUID uuid) {
        NexusPlayer profile = online.get(uuid);
        if (profile == null) {
            return CompletableFuture.completedFuture(null);
        }
        profile.checkpoint(System.currentTimeMillis(), true);
        PlayerRecord r = snapshot(profile);
        return db.forPlayer(uuid).runAsync(c -> save(c, r));
    }

    /** UUIDs of the cached online profiles. */
    public List<UUID> onlineIds() {
        return List.copyOf(online.keySet());
    }

    /** Drops preloaded profiles of players whose login never completed. */
    public void purgeStalePreloads() {
        long now = System.currentTimeMillis();
        preloaded.values().removeIf(p -> now - p.at() > PRELOAD_TTL_MS);
    }

    /** Saves every online profile asynchronously. */
    public CompletableFuture<Void> saveAllAsync() {
        long now = System.currentTimeMillis();
        preloaded.values().removeIf(p -> now - p.at() > PRELOAD_TTL_MS);
        List<PlayerRecord> snapshots = new ArrayList<>();
        for (NexusPlayer profile : online.values()) {
            profile.checkpoint(now, true);
            snapshots.add(snapshot(profile));
        }
        // One write per player in that player's order, so an autosave can never land after (and undo) a quit save.
        return CompletableFuture.allOf(snapshots.stream()
                .map(r -> db.forPlayer(r.uuid()).runAsync(c -> save(c, r)))
                .toArray(CompletableFuture[]::new));
    }

    /** Saves every online profile on the calling thread (used on shutdown). */
    public void saveAllBlocking() {
        long now = System.currentTimeMillis();
        List<PlayerRecord> snapshots = new ArrayList<>();
        for (NexusPlayer profile : online.values()) {
            profile.checkpoint(now, true);
            snapshots.add(snapshot(profile));
        }
        if (snapshots.isEmpty()) {
            return;
        }
        try {
            db.run(c -> saveBatch(c, snapshots));
        } catch (SQLException e) {
            logger.error("Could not save player data on shutdown", e);
        }
    }

    // ---- queries ----

    /** Cached profile of an online player. */
    public Optional<NexusPlayer> get(UUID uuid) {
        return Optional.ofNullable(online.get(uuid));
    }

    public Optional<NexusPlayer> get(Player player) {
        return get(player.getUniqueId());
    }

    public Collection<NexusPlayer> onlineProfiles() {
        return List.copyOf(online.values());
    }

    /** Loads a stored profile (online or offline) by UUID. */
    public CompletableFuture<Optional<PlayerRecord>> lookup(UUID uuid) {
        NexusPlayer cached = online.get(uuid);
        if (cached != null) {
            return CompletableFuture.completedFuture(Optional.of(snapshot(cached)));
        }
        return db.forPlayer(uuid).selectOneAsync("SELECT * FROM " + players + " WHERE uuid = ?", PlayerDataService::mapRecord, uuid);
    }

    /** Finds the most recently seen stored player with this name (case-insensitive). */
    public CompletableFuture<Optional<PlayerRecord>> lookup(String name) {
        for (NexusPlayer p : online.values()) {
            if (p.name().equalsIgnoreCase(name)) {
                return CompletableFuture.completedFuture(Optional.of(snapshot(p)));
            }
        }
        return db.selectOneAsync("SELECT * FROM " + players + " WHERE LOWER(name) = ? ORDER BY last_seen DESC",
                PlayerDataService::mapRecord, name.toLowerCase(Locale.ROOT));
    }

    /** Every stored player profile (for imports and admin tools; can be large, never call per tick). */
    public CompletableFuture<java.util.List<PlayerRecord>> allRecords() {
        return db.selectAsync("SELECT * FROM " + players + " ORDER BY last_seen DESC", PlayerDataService::mapRecord);
    }

    // ---- key/value store ----

    public CompletableFuture<Optional<String>> getData(UUID uuid, String namespace, String key) {
        checkNamespace(namespace);
        return db.forPlayer(uuid).selectOneAsync("SELECT data_value FROM " + data + " WHERE uuid = ? AND namespace = ? AND data_key = ?",
                rs -> rs.getString(1), uuid, namespace, key);
    }

    public CompletableFuture<Map<String, String>> getAllData(UUID uuid, String namespace) {
        checkNamespace(namespace);
        return db.forPlayer(uuid).queryAsync(c -> {
            Map<String, String> out = new java.util.LinkedHashMap<>();
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT data_key, data_value FROM " + data + " WHERE uuid = ? AND namespace = ?")) {
                DatabaseService.bind(ps, uuid, namespace);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.put(rs.getString(1), rs.getString(2));
                    }
                }
            }
            return out;
        });
    }

    public CompletableFuture<Void> setData(UUID uuid, String namespace, String key, String value) {
        checkNamespace(namespace);
        if (value == null) {
            return removeData(uuid, namespace, key);
        }
        String sql = db.type().upsert(data, List.of("uuid", "namespace", "data_key"),
                List.of("uuid", "namespace", "data_key", "data_value"));
        return db.forPlayer(uuid).updateAsync(sql, uuid, namespace, key, value).thenApply(n -> null);
    }

    public CompletableFuture<Void> removeData(UUID uuid, String namespace, String key) {
        checkNamespace(namespace);
        return db.forPlayer(uuid).updateAsync("DELETE FROM " + data + " WHERE uuid = ? AND namespace = ? AND data_key = ?",
                uuid, namespace, key).thenApply(n -> null);
    }

    // ---- internals ----

    NexusPlayer loadOrCreate(UUID uuid, String name) throws SQLException {
        return db.query(c -> loadOrCreate(c, uuid, name));
    }

    /** Loads or creates a profile on one connection (never asks the pool for a second one while holding this). */
    private NexusPlayer loadOrCreate(Connection c, UUID uuid, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT * FROM " + players + " WHERE uuid = ?")) {
            DatabaseService.bind(ps, uuid);
            try (java.sql.ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    PlayerRecord r = mapRecord(rs);
                    return new NexusPlayer(uuid, name, r.firstJoin(), r.lastSeen(), r.playtimeSeconds(), r.bedrock(), false);
                }
            }
        }
        long now = System.currentTimeMillis();
        NexusPlayer created = new NexusPlayer(uuid, name, now, now, 0, false, true);
        save(c, snapshot(created));
        return created;
    }

    private PlayerRecord snapshot(NexusPlayer p) {
        return new PlayerRecord(p.uuid(), p.name(), p.firstJoin(), p.lastSeen(), p.storedPlaytimeSeconds(), p.isBedrock());
    }

    private String upsertSql() {
        return db.type().upsert(players, List.of("uuid"),
                List.of("uuid", "name", "first_join", "last_seen", "playtime", "bedrock"));
    }

    private void save(Connection c, PlayerRecord r) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(upsertSql())) {
            DatabaseService.bind(ps, r.uuid(), r.name(), r.firstJoin(), r.lastSeen(), r.playtimeSeconds(), r.bedrock());
            ps.executeUpdate();
        }
    }

    private void saveBatch(Connection c, List<PlayerRecord> records) throws SQLException {
        boolean auto = c.getAutoCommit();
        c.setAutoCommit(false);
        try (PreparedStatement ps = c.prepareStatement(upsertSql())) {
            for (PlayerRecord r : records) {
                DatabaseService.bind(ps, r.uuid(), r.name(), r.firstJoin(), r.lastSeen(), r.playtimeSeconds(), r.bedrock());
                ps.addBatch();
            }
            ps.executeBatch();
            c.commit();
        } catch (SQLException e) {
            c.rollback();
            throw e;
        } finally {
            c.setAutoCommit(auto);
        }
    }

    private static PlayerRecord mapRecord(ResultSet rs) throws SQLException {
        return new PlayerRecord(UUID.fromString(rs.getString("uuid")), rs.getString("name"),
                rs.getLong("first_join"), rs.getLong("last_seen"), rs.getLong("playtime"), rs.getInt("bedrock") == 1);
    }

    private static void checkNamespace(String namespace) {
        if (namespace == null || !NAMESPACE.matcher(namespace).matches()) {
            throw new IllegalArgumentException("Namespace must match " + NAMESPACE.pattern() + ": " + namespace);
        }
    }
}
