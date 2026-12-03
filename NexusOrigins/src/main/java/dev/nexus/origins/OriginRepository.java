package dev.nexus.origins;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Tables (with NexusCore's prefix): {@code origin_players} (current origin, switches, when picked) and
 * {@code origin_progress} (level, XP, time and ability uses per player and origin). Everything runs off the main
 * thread.
 */
public final class OriginRepository {

    /** Server-wide numbers for one origin. */
    public record OriginTotals(String origin, int members, long abilityUses, long timeMillis, int highest) {
    }

    public record TopEntry(UUID uuid, String name, int level, double total) {
    }

    private final DatabaseService db;
    private final String players;
    private final String progress;
    private final String names;

    public OriginRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.players = db.table("origin_players");
        this.progress = db.table("origin_progress");
        this.names = db.table("players");
        db.migrate("origins", List.of(Migration.of(1, "create origin tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + players + " ("
                        + "uuid CHAR(36) NOT NULL PRIMARY KEY, "
                        + "origin VARCHAR(32), "
                        + "switches INT NOT NULL DEFAULT 0, "
                        + "last_switch BIGINT NOT NULL DEFAULT 0, "
                        + "picked_at BIGINT NOT NULL DEFAULT 0)",
                "CREATE TABLE IF NOT EXISTS " + progress + " ("
                        + "uuid CHAR(36) NOT NULL, "
                        + "origin VARCHAR(32) NOT NULL, "
                        + "level INT NOT NULL, "
                        + "xp DOUBLE NOT NULL, "
                        + "total_xp DOUBLE NOT NULL, "
                        + "time_ms BIGINT NOT NULL DEFAULT 0, "
                        + "ability_uses BIGINT NOT NULL DEFAULT 0, "
                        + "PRIMARY KEY (uuid, origin))"))));
    }

    public CompletableFuture<PlayerOrigin> load(UUID uuid) {
        return db.forPlayer(uuid).queryAsync(conn -> {
            PlayerOrigin data = new PlayerOrigin();
            try (var ps = conn.prepareStatement("SELECT origin, switches, last_switch, picked_at FROM " + players + " WHERE uuid = ?")) {
                DatabaseService.bind(ps, uuid.toString());
                try (var rs = ps.executeQuery()) {
                    if (rs.next()) {
                        data.origin = rs.getString(1);
                        data.switches = rs.getInt(2);
                        data.lastSwitch = rs.getLong(3);
                        data.pickedAt = rs.getLong(4);
                    }
                }
            }
            try (var ps = conn.prepareStatement("SELECT origin, level, xp, total_xp, time_ms, ability_uses FROM " + progress
                    + " WHERE uuid = ?")) {
                DatabaseService.bind(ps, uuid.toString());
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        data.progress.put(rs.getString(1), new PlayerOrigin.Progress(rs.getInt(2), rs.getDouble(3), rs.getDouble(4),
                                rs.getLong(5), rs.getLong(6)));
                    }
                }
            }
            return data;
        });
    }

    /** Writes the player row (when {@code writePlayer}) and the given progress rows in one transaction. */
    public CompletableFuture<Void> save(UUID uuid, String origin, int switches, long lastSwitch, long pickedAt, boolean writePlayer,
                                        Map<String, double[]> rows) {
        String upPlayer = db.type().upsert(players, List.of("uuid"), List.of("uuid", "origin", "switches", "last_switch", "picked_at"));
        String upProgress = db.type().upsert(progress, List.of("uuid", "origin"),
                List.of("uuid", "origin", "level", "xp", "total_xp", "time_ms", "ability_uses"));
        return db.forPlayer(uuid).transactionAsync(conn -> {
            if (writePlayer) {
                try (var ps = conn.prepareStatement(upPlayer)) {
                    DatabaseService.bind(ps, uuid.toString(), origin, switches, lastSwitch, pickedAt);
                    ps.executeUpdate();
                }
            }
            if (!rows.isEmpty()) {
                try (var ps = conn.prepareStatement(upProgress)) {
                    for (Map.Entry<String, double[]> e : rows.entrySet()) {
                        double[] v = e.getValue();
                        DatabaseService.bind(ps, uuid.toString(), e.getKey(), (int) v[0], v[1], v[2], (long) v[3], (long) v[4]);
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            }
            return null;
        });
    }

    /** Removes the player's origin and all their origin progress. */
    public CompletableFuture<Void> delete(UUID uuid) {
        return db.forPlayer(uuid).transactionAsync(conn -> {
            for (String t : List.of(players, progress)) {
                try (var ps = conn.prepareStatement("DELETE FROM " + t + " WHERE uuid = ?")) {
                    DatabaseService.bind(ps, uuid.toString());
                    ps.executeUpdate();
                }
            }
            return null;
        });
    }

    public CompletableFuture<List<OriginTotals>> totals() {
        return db.selectAsync("SELECT g.origin, COUNT(p.uuid), SUM(g.ability_uses), SUM(g.time_ms), MAX(g.level) FROM " + progress
                        + " g LEFT JOIN " + players + " p ON p.uuid = g.uuid AND p.origin = g.origin GROUP BY g.origin",
                rs -> new OriginTotals(rs.getString(1), rs.getInt(2), rs.getLong(3), rs.getLong(4), rs.getInt(5)));
    }

    public CompletableFuture<List<TopEntry>> top(String origin, int limit) {
        return db.selectAsync("SELECT g.uuid, n.name, g.level, g.total_xp FROM " + progress + " g LEFT JOIN " + names
                        + " n ON n.uuid = g.uuid WHERE g.origin = ? ORDER BY g.level DESC, g.total_xp DESC LIMIT " + Math.max(1, limit),
                rs -> new TopEntry(UUID.fromString(rs.getString(1)), rs.getString(2) == null ? "?" : rs.getString(2), rs.getInt(3),
                        rs.getDouble(4)), origin);
    }
}
