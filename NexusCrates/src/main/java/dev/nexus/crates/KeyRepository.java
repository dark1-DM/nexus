package dev.nexus.crates;

import dev.nexus.core.database.DatabaseService;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Virtual crate keys: table {@code <prefix>crate_keys}. Every change is a single atomic statement. */
public final class KeyRepository {

    private final DatabaseService db;
    private final String table;

    public KeyRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("crate_keys");
        // The table is created by OpeningLog's migrations (namespace "crates", version 1).
    }

    public CompletableFuture<Map<String, Integer>> load(UUID uuid) {
        return db.forPlayer(uuid).selectAsync("SELECT crate, amount FROM " + table + " WHERE uuid = ?",
                rs -> Map.entry(rs.getString("crate"), rs.getInt("amount")), uuid).thenApply(rows -> {
                    Map<String, Integer> map = new HashMap<>();
                    rows.forEach(e -> map.put(e.getKey(), e.getValue()));
                    return map;
                });
    }

    /** Adds keys and returns the new amount. */
    public CompletableFuture<Integer> add(UUID uuid, String crate, int amount) {
        return db.forPlayer(uuid).queryAsync(c -> {
            int updated;
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + table + " SET amount = amount + ? WHERE uuid = ? AND crate = ?")) {
                DatabaseService.bind(ps, amount, uuid, crate);
                updated = ps.executeUpdate();
            }
            if (updated == 0) {
                try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + table + " (uuid, crate, amount) VALUES (?, ?, ?)")) {
                    DatabaseService.bind(ps, uuid, crate, Math.max(0, amount));
                    ps.executeUpdate();
                } catch (SQLException raced) {
                    // Another insert won the race: fall back to the update.
                    try (PreparedStatement ps = c.prepareStatement("UPDATE " + table + " SET amount = amount + ? WHERE uuid = ? AND crate = ?")) {
                        DatabaseService.bind(ps, amount, uuid, crate);
                        ps.executeUpdate();
                    }
                }
            }
            return read(c, uuid, crate);
        });
    }

    /** Takes keys only if the player has enough. Returns the new amount, or -1 when they didn't have enough. */
    public CompletableFuture<Integer> take(UUID uuid, String crate, int amount) {
        return db.forPlayer(uuid).queryAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement(
                    "UPDATE " + table + " SET amount = amount - ? WHERE uuid = ? AND crate = ? AND amount >= ?")) {
                DatabaseService.bind(ps, amount, uuid, crate, amount);
                if (ps.executeUpdate() == 0) {
                    return -1;
                }
            }
            return read(c, uuid, crate);
        });
    }

    public CompletableFuture<Void> set(UUID uuid, String crate, int amount) {
        String sql = db.type().upsert(table, List.of("uuid", "crate"), List.of("uuid", "crate", "amount"));
        return db.forPlayer(uuid).updateAsync(sql, uuid, crate, Math.max(0, amount)).thenApply(n -> null);
    }

    private int read(java.sql.Connection c, UUID uuid, String crate) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT amount FROM " + table + " WHERE uuid = ? AND crate = ?")) {
            DatabaseService.bind(ps, uuid, crate);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }
}
