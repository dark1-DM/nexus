package dev.nexus.reputation;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code rep_ratings} (one standing rating per rater and target) and {@code rep_deals} (points earned from finished deals). */
public final class RepStore {

    public record Rating(UUID rater, String raterName, int value, String comment, long at) {
    }

    public record Top(UUID player, int score) {
    }

    private final DatabaseService db;
    private final String ratings;
    private final String deals;

    public RepStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.ratings = db.table("rep_ratings");
        this.deals = db.table("rep_deals");
        db.migrate("reputation", List.of(Migration.of(1, "create reputation tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + ratings + " (rater CHAR(36) NOT NULL, target CHAR(36) NOT NULL, rater_name VARCHAR(32) NOT NULL, value_pm INT NOT NULL, "
                        + "comment VARCHAR(200) NOT NULL, updated_at BIGINT NOT NULL, PRIMARY KEY (rater, target))",
                "CREATE INDEX " + d.table("idx_rep_ratings_target") + " ON " + ratings + " (target)",
                "CREATE TABLE IF NOT EXISTS " + deals + " (id " + d.type().autoIncrementPrimaryKey() + ", a CHAR(36) NOT NULL, b CHAR(36) NOT NULL, points INT NOT NULL, "
                        + "cents BIGINT NOT NULL, source VARCHAR(24) NOT NULL, at_ms BIGINT NOT NULL)",
                "CREATE INDEX " + d.table("idx_rep_deals_a") + " ON " + deals + " (a)",
                "CREATE INDEX " + d.table("idx_rep_deals_b") + " ON " + deals + " (b)"))));
    }

    /** Sets (replaces) the rating of {@code rater} for {@code target}. Returns the time of the previous rating, or 0. */
    public CompletableFuture<Long> rate(UUID rater, String raterName, UUID target, int value, String comment, long now, long cooldownMs) {
        return db.transactionAsync(c -> {
            long last = 0;
            try (var st = c.prepareStatement("SELECT updated_at FROM " + ratings + " WHERE rater = ? AND target = ?")) {
                st.setString(1, rater.toString());
                st.setString(2, target.toString());
                try (var rs = st.executeQuery()) {
                    if (rs.next()) {
                        last = rs.getLong(1);
                    }
                }
            }
            if (last > 0 && now - last < cooldownMs) {
                return -last;
            }
            try (var st = c.prepareStatement("DELETE FROM " + ratings + " WHERE rater = ? AND target = ?")) {
                st.setString(1, rater.toString());
                st.setString(2, target.toString());
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + ratings + " (rater, target, rater_name, value_pm, comment, updated_at) VALUES (?,?,?,?,?,?)")) {
                st.setString(1, rater.toString());
                st.setString(2, target.toString());
                st.setString(3, raterName);
                st.setInt(4, value);
                st.setString(5, comment);
                st.setLong(6, now);
                st.executeUpdate();
            }
            return 0L;
        });
    }

    public CompletableFuture<Boolean> removeRating(UUID rater, UUID target) {
        return db.updateAsync("DELETE FROM " + ratings + " WHERE rater = ? AND target = ?", rater.toString(), target.toString()).thenApply(n -> n > 0);
    }

    /** Records a deal and the points both sides earn, unless a daily cap says otherwise. Returns the points granted (0 if capped). */
    public int deal(UUID a, UUID b, int points, long cents, String source, long now, int pairPerDay, int playerPerDay) throws SQLException {
        return db.transaction(c -> {
            long dayStart = now - 86_400_000L;
            if (count(c, "SELECT COALESCE(SUM(points),0) FROM " + deals + " WHERE at_ms > ? AND ((a = ? AND b = ?) OR (a = ? AND b = ?))", dayStart, a, b, b, a) >= pairPerDay) {
                return 0;
            }
            if (count(c, "SELECT COALESCE(SUM(points),0) FROM " + deals + " WHERE at_ms > ? AND (a = ? OR b = ?)", dayStart, a, a, null, null) >= playerPerDay
                    || count(c, "SELECT COALESCE(SUM(points),0) FROM " + deals + " WHERE at_ms > ? AND (a = ? OR b = ?)", dayStart, b, b, null, null) >= playerPerDay) {
                return 0;
            }
            try (var st = c.prepareStatement("INSERT INTO " + deals + " (a, b, points, cents, source, at_ms) VALUES (?,?,?,?,?,?)")) {
                st.setString(1, a.toString());
                st.setString(2, b.toString());
                st.setInt(3, points);
                st.setLong(4, cents);
                st.setString(5, source);
                st.setLong(6, now);
                st.executeUpdate();
            }
            return points;
        });
    }

    private static long count(Connection c, String sql, long since, UUID x, UUID y, UUID z, UUID w) throws SQLException {
        try (var st = c.prepareStatement(sql)) {
            st.setLong(1, since);
            st.setString(2, x.toString());
            st.setString(3, y.toString());
            if (z != null) {
                st.setString(4, z.toString());
                st.setString(5, w.toString());
            }
            try (var rs = st.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    public boolean hadDeal(UUID a, UUID b) throws SQLException {
        return db.selectOne("SELECT 1 FROM " + deals + " WHERE (a = ? AND b = ?) OR (a = ? AND b = ?) LIMIT 1", rs -> 1, a.toString(), b.toString(), b.toString(), a.toString()).isPresent();
    }

    /** Score = sum of ratings received + deal points. */
    public CompletableFuture<Integer> score(UUID player) {
        String id = player.toString();
        return db.selectOneAsync("SELECT (SELECT COALESCE(SUM(value_pm),0) FROM " + ratings + " WHERE target = ?) + (SELECT COALESCE(SUM(points),0) FROM " + deals
                + " WHERE a = ? OR b = ?)", rs -> rs.getInt(1), id, id, id).thenApply(o -> o.orElse(0));
    }

    public CompletableFuture<int[]> counts(UUID player) {
        String id = player.toString();
        return db.selectOneAsync("SELECT (SELECT COUNT(*) FROM " + ratings + " WHERE target = ? AND value_pm > 0), (SELECT COUNT(*) FROM " + ratings
                + " WHERE target = ? AND value_pm < 0), (SELECT COUNT(*) FROM " + deals + " WHERE a = ? OR b = ?)", rs -> new int[]{rs.getInt(1), rs.getInt(2), rs.getInt(3)},
                id, id, id, id).thenApply(o -> o.orElse(new int[3]));
    }

    public CompletableFuture<List<Rating>> received(UUID player, int limit) {
        return db.selectAsync("SELECT rater, rater_name, value_pm, comment, updated_at FROM " + ratings + " WHERE target = ? ORDER BY updated_at DESC LIMIT " + limit,
                rs -> new Rating(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getLong(5)), player.toString());
    }

    public CompletableFuture<List<Top>> top(int limit) {
        return db.selectAsync("SELECT p, SUM(s) AS total FROM (SELECT target AS p, value_pm AS s FROM " + ratings + " UNION ALL SELECT a, points FROM " + deals
                + " UNION ALL SELECT b, points FROM " + deals + ") t GROUP BY p ORDER BY total DESC LIMIT " + limit,
                rs -> new Top(UUID.fromString(rs.getString(1)), rs.getInt(2)));
    }
}
