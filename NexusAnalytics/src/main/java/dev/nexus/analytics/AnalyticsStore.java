package dev.nexus.analytics;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code an_sessions}, {@code an_samples} and {@code an_counters}. Only UUIDs, times and counts; no addresses. */
public final class AnalyticsStore {

    public record Session(long id, UUID player, long joinedAt, long leftAt, boolean first, boolean bedrock, String server) {
    }

    public record Sample(long at, String server, int online, double tps, int memoryMb, int entities) {
    }

    private final DatabaseService db;
    private final String sessions;
    private final String samples;
    private final String counters;

    public AnalyticsStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.sessions = db.table("an_sessions");
        this.samples = db.table("an_samples");
        this.counters = db.table("an_counters");
        db.migrate("analytics", List.of(Migration.of(1, "create analytics tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + sessions + " ("
                        + "id " + d.type().autoIncrementPrimaryKey() + ", "
                        + "player CHAR(36) NOT NULL, "
                        + "joined_at BIGINT NOT NULL, "
                        + "left_at BIGINT NOT NULL, "
                        + "last_seen BIGINT NOT NULL, "
                        + "first_ever INT NOT NULL, "
                        + "bedrock INT NOT NULL, "
                        + "server VARCHAR(64) NOT NULL)",
                "CREATE INDEX " + d.table("idx_an_sessions_joined") + " ON " + sessions + " (joined_at)",
                "CREATE INDEX " + d.table("idx_an_sessions_player") + " ON " + sessions + " (player, joined_at)",
                "CREATE TABLE IF NOT EXISTS " + samples + " ("
                        + "taken_at BIGINT NOT NULL, "
                        + "server VARCHAR(64) NOT NULL, "
                        + "online INT NOT NULL, "
                        + "tps DOUBLE NOT NULL, "
                        + "memory_mb INT NOT NULL, "
                        + "entities INT NOT NULL)",
                "CREATE INDEX " + d.table("idx_an_samples_at") + " ON " + samples + " (taken_at)",
                "CREATE TABLE IF NOT EXISTS " + counters + " ("
                        + "day INT NOT NULL, "
                        + "server VARCHAR(64) NOT NULL, "
                        + "name VARCHAR(64) NOT NULL, "
                        + "cnt BIGINT NOT NULL, "
                        + "PRIMARY KEY (day, server, name))"))));
    }

    public CompletableFuture<Long> openSession(UUID player, long now, boolean first, boolean bedrock, String server) {
        return db.transactionAsync(c -> {
            try (var st = c.prepareStatement("INSERT INTO " + sessions + " (player, joined_at, left_at, last_seen, first_ever, bedrock, server) VALUES (?,?,0,?,?,?,?)",
                    java.sql.Statement.RETURN_GENERATED_KEYS)) {
                st.setString(1, player.toString());
                st.setLong(2, now);
                st.setLong(3, now);
                st.setInt(4, first ? 1 : 0);
                st.setInt(5, bedrock ? 1 : 0);
                st.setString(6, server);
                st.executeUpdate();
                try (var keys = st.getGeneratedKeys()) {
                    keys.next();
                    return keys.getLong(1);
                }
            }
        });
    }

    public CompletableFuture<Integer> closeSession(long id, long now) {
        return db.updateAsync("UPDATE " + sessions + " SET left_at = ?, last_seen = ? WHERE id = ? AND left_at = 0", now, now, id);
    }

    public CompletableFuture<Integer> heartbeat(List<Long> ids, long now) {
        if (ids.isEmpty()) {
            return CompletableFuture.completedFuture(0);
        }
        String in = String.join(",", java.util.Collections.nCopies(ids.size(), "?"));
        Object[] params = new Object[ids.size() + 1];
        params[0] = now;
        for (int i = 0; i < ids.size(); i++) {
            params[i + 1] = ids.get(i);
        }
        return db.updateAsync("UPDATE " + sessions + " SET last_seen = ? WHERE left_at = 0 AND id IN (" + in + ")", params);
    }

    /** After a crash: sessions of this server that never closed end when we last saw them. */
    public CompletableFuture<Integer> closeDangling(String server) {
        return db.updateAsync("UPDATE " + sessions + " SET left_at = last_seen WHERE left_at = 0 AND server = ?", server);
    }

    public CompletableFuture<Integer> insertSample(Sample s) {
        return db.updateAsync("INSERT INTO " + samples + " (taken_at, server, online, tps, memory_mb, entities) VALUES (?,?,?,?,?,?)",
                s.at(), s.server(), s.online(), s.tps(), s.memoryMb(), s.entities());
    }

    public CompletableFuture<Integer> addCounters(int day, String server, Map<String, Long> add) {
        return db.transactionAsync(c -> {
            int rows = 0;
            for (var e : add.entrySet()) {
                int n;
                try (var st = c.prepareStatement("UPDATE " + counters + " SET cnt = cnt + ? WHERE day = ? AND server = ? AND name = ?")) {
                    st.setLong(1, e.getValue());
                    st.setInt(2, day);
                    st.setString(3, server);
                    st.setString(4, e.getKey());
                    n = st.executeUpdate();
                }
                if (n == 0) {
                    try (var st = c.prepareStatement("INSERT INTO " + counters + " (day, server, name, cnt) VALUES (?,?,?,?)")) {
                        st.setInt(1, day);
                        st.setString(2, server);
                        st.setString(3, e.getKey());
                        st.setLong(4, e.getValue());
                        st.executeUpdate();
                    }
                }
                rows++;
            }
            return rows;
        });
    }

    public CompletableFuture<List<Session>> sessionsBetween(long from, long to) {
        return db.selectAsync("SELECT id, player, joined_at, left_at, last_seen, first_ever, bedrock, server FROM " + sessions
                + " WHERE joined_at >= ? AND joined_at < ? ORDER BY joined_at", rs -> new Session(rs.getLong(1), UUID.fromString(rs.getString(2)),
                rs.getLong(3), rs.getLong(4) == 0 ? rs.getLong(5) : rs.getLong(4), rs.getInt(6) == 1, rs.getInt(7) == 1, rs.getString(8)), from, to);
    }

    public CompletableFuture<List<Session>> sessionsOf(UUID player, int limit) {
        return db.selectAsync("SELECT id, player, joined_at, left_at, last_seen, first_ever, bedrock, server FROM " + sessions
                + " WHERE player = ? ORDER BY joined_at DESC LIMIT " + Math.max(1, limit), rs -> new Session(rs.getLong(1), UUID.fromString(rs.getString(2)),
                rs.getLong(3), rs.getLong(4) == 0 ? rs.getLong(5) : rs.getLong(4), rs.getInt(6) == 1, rs.getInt(7) == 1, rs.getString(8)), player.toString());
    }

    public CompletableFuture<List<Sample>> samplesBetween(long from, long to) {
        return db.selectAsync("SELECT taken_at, server, online, tps, memory_mb, entities FROM " + samples + " WHERE taken_at >= ? AND taken_at < ? ORDER BY taken_at",
                rs -> new Sample(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getDouble(4), rs.getInt(5), rs.getInt(6)), from, to);
    }

    public CompletableFuture<Map<String, Long>> counterTotals(int fromDay, int toDay) {
        return db.selectAsync("SELECT name, SUM(cnt) FROM " + counters + " WHERE day >= ? AND day <= ? GROUP BY name ORDER BY SUM(cnt) DESC",
                rs -> Map.entry(rs.getString(1), rs.getLong(2)), fromDay, toDay).thenApply(list -> {
            Map<String, Long> m = new java.util.LinkedHashMap<>();
            list.forEach(e -> m.put(e.getKey(), e.getValue()));
            return m;
        });
    }

    public CompletableFuture<Integer> purge(long cutoffMillis, int cutoffDay) {
        return db.transactionAsync(c -> {
            int n = 0;
            for (String sql : List.of("DELETE FROM " + sessions + " WHERE joined_at < ?", "DELETE FROM " + samples + " WHERE taken_at < ?")) {
                try (var st = c.prepareStatement(sql)) {
                    st.setLong(1, cutoffMillis);
                    n += st.executeUpdate();
                }
            }
            try (var st = c.prepareStatement("DELETE FROM " + counters + " WHERE day < ?")) {
                st.setInt(1, cutoffDay);
                n += st.executeUpdate();
            }
            return n;
        });
    }

    /** Removes everything about one player (privacy request). */
    public CompletableFuture<Integer> forget(UUID player) {
        return db.updateAsync("DELETE FROM " + sessions + " WHERE player = ?", player.toString());
    }
}
