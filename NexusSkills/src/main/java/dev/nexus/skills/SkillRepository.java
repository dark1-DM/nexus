package dev.nexus.skills;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Table {@code <prefix>skill_levels}: one row per player and skill (level, progress XP, total XP, counted actions).
 * Leaderboards join NexusCore's {@code <prefix>players} table for names. Everything runs off the main thread.
 */
public final class SkillRepository {

    /** One leaderboard row. {@code skill} is null for the power-level board. */
    public record TopEntry(UUID uuid, String name, int level, double total) {
    }

    /** Server-wide numbers for one skill. */
    public record SkillTotals(String skill, int players, double totalXp, int highest, double averageLevel) {
    }

    private final DatabaseService db;
    private final String table;
    private final String players;

    public SkillRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("skill_levels");
        this.players = db.table("players");
        db.migrate("skills", List.of(Migration.of(1, "create skill levels", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "uuid CHAR(36) NOT NULL, "
                        + "skill VARCHAR(32) NOT NULL, "
                        + "level INT NOT NULL, "
                        + "xp DOUBLE NOT NULL, "
                        + "total_xp DOUBLE NOT NULL, "
                        + "actions BIGINT NOT NULL DEFAULT 0, "
                        + "PRIMARY KEY (uuid, skill))",
                "CREATE INDEX " + d.table("skill_levels_rank_idx") + " ON " + table + " (skill, level, total_xp)"))));
    }

    public CompletableFuture<PlayerSkills> load(UUID uuid) {
        return db.forPlayer(uuid).selectAsync("SELECT skill, level, xp, total_xp, actions FROM " + table + " WHERE uuid = ?",
                rs -> new Object[]{rs.getString(1), rs.getInt(2), rs.getDouble(3), rs.getDouble(4), rs.getLong(5)}, uuid)
                .thenApply(rows -> {
                    PlayerSkills data = new PlayerSkills();
                    for (Object[] r : rows) {
                        data.skills.put((String) r[0], new PlayerSkills.Entry((Integer) r[1], (Double) r[2], (Double) r[3],
                                (Long) r[4]));
                    }
                    return data;
                });
    }

    /** Writes the given entries in one transaction. */
    public CompletableFuture<Void> save(UUID uuid, Map<String, double[]> rows) {
        if (rows.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        String sql = db.type().upsert(table, List.of("uuid", "skill"), List.of("uuid", "skill", "level", "xp", "total_xp", "actions"));
        return db.forPlayer(uuid).transactionAsync(conn -> {
            try (var ps = conn.prepareStatement(sql)) {
                for (Map.Entry<String, double[]> e : rows.entrySet()) {
                    double[] v = e.getValue();
                    DatabaseService.bind(ps, uuid.toString(), e.getKey(), (int) v[0], v[1], v[2], (long) v[3]);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return null;
        });
    }

    public CompletableFuture<Integer> delete(UUID uuid, String skill) {
        return skill == null
                ? db.forPlayer(uuid).updateAsync("DELETE FROM " + table + " WHERE uuid = ?", uuid)
                : db.forPlayer(uuid).updateAsync("DELETE FROM " + table + " WHERE uuid = ? AND skill = ?", uuid, skill);
    }

    public CompletableFuture<List<TopEntry>> top(String skill, int limit) {
        return db.selectAsync("SELECT s.uuid, p.name, s.level, s.total_xp FROM " + table + " s LEFT JOIN " + players
                        + " p ON p.uuid = s.uuid WHERE s.skill = ? ORDER BY s.level DESC, s.total_xp DESC LIMIT " + Math.max(1, limit),
                rs -> new TopEntry(UUID.fromString(rs.getString(1)), name(rs.getString(2)), rs.getInt(3), rs.getDouble(4)), skill);
    }

    /** Sum of the levels in the given skills per player (skills a player never trained count as level 1). */
    public CompletableFuture<List<TopEntry>> topPower(List<String> skills, int limit) {
        if (skills.isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        String in = String.join(",", java.util.Collections.nCopies(skills.size(), "?"));
        int untrained = skills.size();
        Object[] params = skills.toArray();
        return db.selectAsync("SELECT s.uuid, MAX(p.name), SUM(s.level) - COUNT(*) + " + untrained + " AS power, SUM(s.total_xp) FROM "
                        + table + " s LEFT JOIN " + players + " p ON p.uuid = s.uuid WHERE s.skill IN (" + in + ") GROUP BY s.uuid"
                        + " ORDER BY power DESC, SUM(s.total_xp) DESC LIMIT " + Math.max(1, limit),
                rs -> new TopEntry(UUID.fromString(rs.getString(1)), name(rs.getString(2)), rs.getInt(3), rs.getDouble(4)), params);
    }

    /** Position of a player in one skill's ranking (1 = best), or 0 when they have no row. */
    public CompletableFuture<Integer> rank(UUID uuid, String skill) {
        return db.queryAsync(conn -> {
            int level;
            double total;
            try (var ps = conn.prepareStatement("SELECT level, total_xp FROM " + table + " WHERE uuid = ? AND skill = ?")) {
                DatabaseService.bind(ps, uuid.toString(), skill);
                try (var rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return 0;
                    }
                    level = rs.getInt(1);
                    total = rs.getDouble(2);
                }
            }
            try (var ps = conn.prepareStatement("SELECT COUNT(*) FROM " + table
                    + " WHERE skill = ? AND (level > ? OR (level = ? AND total_xp > ?))")) {
                DatabaseService.bind(ps, skill, level, level, total);
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1) + 1;
                }
            }
        });
    }

    public CompletableFuture<List<SkillTotals>> totals() {
        return db.selectAsync("SELECT skill, COUNT(*), SUM(total_xp), MAX(level), AVG(level) FROM " + table + " GROUP BY skill",
                rs -> new SkillTotals(rs.getString(1), rs.getInt(2), rs.getDouble(3), rs.getInt(4), rs.getDouble(5)));
    }

    private static String name(String n) {
        return n == null ? "?" : n;
    }

}
