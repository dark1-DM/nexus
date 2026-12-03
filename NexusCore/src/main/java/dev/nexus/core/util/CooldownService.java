package dev.nexus.core.util;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Cooldown tracker shared by Nexus plugins. Keys are free-form, e.g. {@code "homes:teleport"}.
 * <p>
 * {@link #set} cooldowns live in memory and end on restart. {@link #setPersistent} cooldowns are also stored in the
 * database (table {@code cooldowns}) and are loaded again when the player logs in, so they survive restarts and
 * relogs. Both kinds are read with {@link #remaining} / {@link #isActive}.
 */
@dev.nexus.core.api.ApiStatus.Stable
public final class CooldownService implements Listener {

    private final Map<UUID, Map<String, Long>> expiries = new ConcurrentHashMap<>();
    private volatile DatabaseService db;
    private volatile String table;

    /** Enables persistent cooldowns; creates the table if needed. Blocking, call on enable. */
    public void attachStore(DatabaseService database) throws SQLException {
        String t = database.table("cooldowns");
        database.migrate("core-cooldowns", List.of(
                Migration.of(1, "persistent cooldowns", database, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + t + " ("
                                + "uuid CHAR(36) NOT NULL, "
                                + "cd_key VARCHAR(128) NOT NULL, "
                                + "expires_at BIGINT NOT NULL, "
                                + "PRIMARY KEY (uuid, cd_key))"))));
        this.table = t;
        this.db = database;
    }

    /** Starts an in-memory cooldown of {@code millis} for the player and key. */
    public void set(UUID player, String key, long millis) {
        if (millis <= 0) {
            clear(player, key);
            return;
        }
        expiries.computeIfAbsent(player, k -> new ConcurrentHashMap<>()).put(key, System.currentTimeMillis() + millis);
    }

    /**
     * Starts a cooldown that survives restarts (stored asynchronously). Falls back to an in-memory cooldown when no
     * database is attached.
     */
    public CompletableFuture<Void> setPersistent(UUID player, String key, long millis) {
        if (millis <= 0) {
            return clearPersistent(player, key);
        }
        long expiry = System.currentTimeMillis() + millis;
        expiries.computeIfAbsent(player, k -> new ConcurrentHashMap<>()).put(key, expiry);
        DatabaseService database = db;
        if (database == null) {
            return CompletableFuture.completedFuture(null);
        }
        return database.forPlayer(player).runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement(database.type().upsert(table, List.of("uuid", "cd_key"),
                    List.of("uuid", "cd_key", "expires_at")))) {
                ps.setString(1, player.toString());
                ps.setString(2, key);
                ps.setLong(3, expiry);
                ps.executeUpdate();
            }
        });
    }

    /** Ends a persistent cooldown now, in memory and in the database. */
    public CompletableFuture<Void> clearPersistent(UUID player, String key) {
        clear(player, key);
        DatabaseService database = db;
        if (database == null) {
            return CompletableFuture.completedFuture(null);
        }
        return database.forPlayer(player).runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + table + " WHERE uuid = ? AND cd_key = ?")) {
                ps.setString(1, player.toString());
                ps.setString(2, key);
                ps.executeUpdate();
            }
        });
    }

    /** Loads a player's stored cooldowns into memory. Blocking; NexusCore calls it during async pre-login. */
    public void loadBlocking(UUID player) throws SQLException {
        DatabaseService database = db;
        if (database == null) {
            return;
        }
        long now = System.currentTimeMillis();
        // In this player's order, so a cooldown write still queued from their last session is read back.
        database.forPlayer(player).runBlocking(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT cd_key, expires_at FROM " + table + " WHERE uuid = ? AND expires_at > ?")) {
                ps.setString(1, player.toString());
                ps.setLong(2, now);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        String key = rs.getString(1);
                        expiries.computeIfAbsent(player, k -> new ConcurrentHashMap<>()).merge(key, rs.getLong(2), Math::max);
                    }
                }
            }
        }, 10);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPreLogin(AsyncPlayerPreLoginEvent event) {
        if (event.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) {
            return;
        }
        try {
            loadBlocking(event.getUniqueId());
        } catch (SQLException e) {
            // Logged by the caller's logger is not available here; the cooldowns simply start empty.
            java.util.logging.Logger.getLogger("NexusCore").warning("Could not load cooldowns for "
                    + event.getUniqueId() + ": " + NexusLogger.mask(e.getMessage()));
        }
    }

    /** Remaining cooldown in milliseconds, or 0 when none is active. */
    public long remaining(UUID player, String key) {
        Map<String, Long> map = expiries.get(player);
        if (map == null) {
            return 0;
        }
        Long expiry = map.get(key);
        if (expiry == null) {
            return 0;
        }
        long left = expiry - System.currentTimeMillis();
        if (left <= 0) {
            map.remove(key, expiry);
            return 0;
        }
        return left;
    }

    public boolean isActive(UUID player, String key) {
        return remaining(player, key) > 0;
    }

    /** Ends an in-memory cooldown. Use {@link #clearPersistent} for stored ones. */
    public void clear(UUID player, String key) {
        Map<String, Long> map = expiries.get(player);
        if (map != null) {
            map.remove(key);
        }
    }

    /** Forgets every in-memory cooldown of a player (stored ones come back on their next login). */
    public void clearAll(UUID player) {
        expiries.remove(player);
    }

    /** Drops expired entries in memory and in the database; NexusCore calls this periodically off the main thread. */
    public void purgeExpired() {
        long now = System.currentTimeMillis();
        expiries.values().forEach(map -> map.values().removeIf(expiry -> expiry <= now));
        expiries.values().removeIf(Map::isEmpty);
        DatabaseService database = db;
        if (database != null && !database.isClosed()) {
            try {
                database.update("DELETE FROM " + table + " WHERE expires_at <= ?", now);
            } catch (SQLException ignored) {
                // Next purge tries again.
            }
        }
    }
}
