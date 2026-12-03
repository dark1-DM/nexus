package dev.nexus.quests;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Tables:
 * <ul>
 *   <li>{@code quest_progress}: one row per player, quest and period ("D2026-01-10", "W2026-01-05", "P" for story and
 *   permanent quests, "R" for repeatable quests).</li>
 *   <li>{@code quest_stats} (v2): how often a player completed each quest and when last.</li>
 *   <li>{@code quest_players} (v2): quest XP per player.</li>
 * </ul>
 * Migration v2 only adds tables and fills quest_stats from existing completed rows; nothing is changed or removed.
 */
public final class QuestRepository {

    /** A stored row before it is matched to a quest definition. */
    public record Row(String quest, String period, String progress, boolean completed, boolean claimed) {
    }

    /** A completion count. */
    public record StatRow(String quest, int completions, long lastCompleted) {
    }

    /** Everything stored for one player. */
    public record Loaded(List<Row> rows, List<StatRow> stats, long xp) {
    }

    private final DatabaseService db;
    private final String table;
    private final String stats;
    private final String players;

    public QuestRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("quest_progress");
        this.stats = db.table("quest_stats");
        this.players = db.table("quest_players");
        db.migrate("quests", List.of(
                Migration.of(1, "create quest progress table", db, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + table + " ("
                                + "uuid CHAR(36) NOT NULL, "
                                + "quest VARCHAR(48) NOT NULL, "
                                + "period VARCHAR(16) NOT NULL, "
                                + "progress VARCHAR(255) NOT NULL, "
                                + "completed INT NOT NULL, "
                                + "claimed INT NOT NULL, "
                                + "PRIMARY KEY (uuid, quest, period))")),
                Migration.of(2, "quest completions and quest XP", db, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + stats + " ("
                                + "uuid CHAR(36) NOT NULL, "
                                + "quest VARCHAR(48) NOT NULL, "
                                + "completions INT NOT NULL, "
                                + "last_completed BIGINT NOT NULL, "
                                + "PRIMARY KEY (uuid, quest))",
                        "CREATE TABLE IF NOT EXISTS " + players + " ("
                                + "uuid CHAR(36) NOT NULL PRIMARY KEY, "
                                + "xp BIGINT NOT NULL)",
                        "INSERT INTO " + stats + " (uuid, quest, completions, last_completed) "
                                + "SELECT uuid, quest, COUNT(*), 0 FROM " + table + " WHERE completed <> 0 GROUP BY uuid, quest"))));
    }

    public CompletableFuture<Loaded> loadAll(UUID uuid, List<String> periods) {
        StringBuilder in = new StringBuilder();
        List<Object> params = new ArrayList<>();
        params.add(uuid);
        for (String p : periods) {
            in.append(in.isEmpty() ? "?" : ",?");
            params.add(p);
        }
        String rowsSql = "SELECT quest, period, progress, completed, claimed FROM " + table + " WHERE uuid = ? AND period IN (" + in + ")";
        String statsSql = "SELECT quest, completions, last_completed FROM " + stats + " WHERE uuid = ?";
        String xpSql = "SELECT xp FROM " + players + " WHERE uuid = ?";
        Object[] rowParams = params.toArray();
        return db.forPlayer(uuid).queryAsync(conn -> {
            List<Row> rows = new ArrayList<>();
            try (var ps = conn.prepareStatement(rowsSql)) {
                DatabaseService.bind(ps, rowParams);
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        rows.add(new Row(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4) != 0, rs.getInt(5) != 0));
                    }
                }
            }
            List<StatRow> st = new ArrayList<>();
            try (var ps = conn.prepareStatement(statsSql)) {
                DatabaseService.bind(ps, uuid);
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        st.add(new StatRow(rs.getString(1), rs.getInt(2), rs.getLong(3)));
                    }
                }
            }
            long xp = 0;
            try (var ps = conn.prepareStatement(xpSql)) {
                DatabaseService.bind(ps, uuid);
                try (var rs = ps.executeQuery()) {
                    if (rs.next()) {
                        xp = rs.getLong(1);
                    }
                }
            }
            return new Loaded(rows, st, xp);
        });
    }

    /** Progress rows only (kept for tools and tests). */
    public CompletableFuture<List<Row>> load(UUID uuid, List<String> periods) {
        return loadAll(uuid, periods).thenApply(Loaded::rows);
    }

    private String upsert() {
        return db.type().upsert(table, List.of("uuid", "quest", "period"),
                List.of("uuid", "quest", "period", "progress", "completed", "claimed"));
    }

    /** One batch of changes for a player. */
    public record Batch(List<Object[]> progress, List<Object[]> stats, Long xp) {
        public boolean isEmpty() {
            return progress.isEmpty() && stats.isEmpty() && xp == null;
        }
    }

    static Batch batch(UUID uuid, List<QuestProgress> rows, Map<String, PlayerQuests.Stat> changedStats, Long xp) {
        List<Object[]> p = new ArrayList<>();
        for (QuestProgress r : rows) {
            p.add(new Object[]{uuid, r.quest(), r.period(), r.countsText(), r.isCompleted(), r.isClaimed()});
        }
        List<Object[]> s = new ArrayList<>();
        changedStats.forEach((quest, st) -> s.add(new Object[]{uuid, quest, st.completions, st.lastCompleted}));
        return new Batch(p, s, xp);
    }

    private void write(java.sql.Connection conn, UUID uuid, Batch b) throws SQLException {
        if (!b.progress().isEmpty()) {
            try (var ps = conn.prepareStatement(upsert())) {
                for (Object[] p : b.progress()) {
                    DatabaseService.bind(ps, p);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        }
        if (!b.stats().isEmpty()) {
            String sql = db.type().upsert(stats, List.of("uuid", "quest"), List.of("uuid", "quest", "completions", "last_completed"));
            try (var ps = conn.prepareStatement(sql)) {
                for (Object[] p : b.stats()) {
                    DatabaseService.bind(ps, p);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        }
        if (b.xp() != null) {
            String sql = db.type().upsert(players, List.of("uuid"), List.of("uuid", "xp"));
            try (var ps = conn.prepareStatement(sql)) {
                DatabaseService.bind(ps, uuid, b.xp());
                ps.executeUpdate();
            }
        }
    }

    public CompletableFuture<Void> saveAsync(UUID uuid, Batch batch) {
        return db.forPlayer(uuid).runAsync(conn -> write(conn, uuid, batch));
    }

    /** Blocking save, used when the plugin shuts down. */
    public void saveNow(UUID uuid, Batch batch) throws SQLException {
        db.forPlayer(uuid).runBlocking(conn -> write(conn, uuid, batch), 10);
    }

    /** Deletes rows of a player: all (also completions and XP), one quest, or every row of the given periods. */
    public CompletableFuture<Void> delete(UUID uuid, String quest, List<String> periods) {
        if (quest != null) {
            return db.forPlayer(uuid).runAsync(conn -> {
                for (String t : List.of(table, stats)) {
                    try (var ps = conn.prepareStatement("DELETE FROM " + t + " WHERE uuid = ? AND quest = ?")) {
                        DatabaseService.bind(ps, uuid, quest);
                        ps.executeUpdate();
                    }
                }
            });
        }
        if (periods != null) {
            return db.forPlayer(uuid).runAsync(conn -> {
                for (String p : periods) {
                    try (var ps = conn.prepareStatement("DELETE FROM " + table + " WHERE uuid = ? AND period = ?")) {
                        DatabaseService.bind(ps, uuid, p);
                        ps.executeUpdate();
                    }
                }
            });
        }
        return db.forPlayer(uuid).runAsync(conn -> {
            for (String t : List.of(table, stats, players)) {
                try (var ps = conn.prepareStatement("DELETE FROM " + t + " WHERE uuid = ?")) {
                    DatabaseService.bind(ps, uuid);
                    ps.executeUpdate();
                }
            }
        });
    }

    /** Deletes one quest's row of one period (abandoning an accepted quest). */
    public CompletableFuture<Void> deleteRow(UUID uuid, String quest, String period) {
        return db.forPlayer(uuid).updateAsync("DELETE FROM " + table + " WHERE uuid = ? AND quest = ? AND period = ?", uuid, quest, period)
                .thenApply(n -> null);
    }

    /** Most completions, for /quests top. */
    public CompletableFuture<List<Map.Entry<UUID, Integer>>> top(int limit) {
        return db.selectAsync("SELECT uuid, SUM(completions) AS c FROM " + stats + " GROUP BY uuid ORDER BY c DESC LIMIT ?",
                rs -> Map.entry(UUID.fromString(rs.getString(1)), rs.getInt(2)), limit);
    }
}
