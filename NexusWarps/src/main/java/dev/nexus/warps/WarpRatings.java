package dev.nexus.warps;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Warp ratings (Stage 5): every player can give a warp 1-5 stars once (rating again replaces it). Averages are
 * loaded on enable and kept in memory; the table is {@code <prefix>warp_ratings}.
 */
public final class WarpRatings {

    /** Sum and count of a warp's ratings. */
    public record Score(long sum, int count) {

        public double average() {
            return count == 0 ? 0 : (double) sum / count;
        }
    }

    private static volatile WarpRatings current;

    private final DatabaseService db;
    private final String table;
    private final Map<String, Score> scores = new ConcurrentHashMap<>();
    private final Map<String, Integer> own = new ConcurrentHashMap<>();

    public WarpRatings(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("warp_ratings");
        db.migrate("warp-ratings", List.of(Migration.of(1, "warp ratings (Stage 5)", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "name_key VARCHAR(32) NOT NULL, "
                        + "player CHAR(36) NOT NULL, "
                        + "stars INT NOT NULL, "
                        + "rated_at BIGINT NOT NULL, "
                        + "PRIMARY KEY (name_key, player))"))));
        for (Object[] row : db.select("SELECT name_key, player, stars FROM " + table,
                rs -> new Object[]{rs.getString(1), rs.getString(2), rs.getInt(3)})) {
            String key = (String) row[0];
            int stars = (Integer) row[2];
            scores.merge(key, new Score(stars, 1), (a, b) -> new Score(a.sum() + b.sum(), a.count() + b.count()));
            own.put(key + ":" + row[1], stars);
        }
        current = this;
    }

    /** The instance of the running plugin (for the rating sort order). */
    static WarpRatings current() {
        return current;
    }

    public Score score(String warpKey) {
        return scores.getOrDefault(warpKey, new Score(0, 0));
    }

    /** The player's own rating of a warp, 0 when not rated. */
    public int rating(String warpKey, UUID player) {
        return own.getOrDefault(warpKey + ":" + player, 0);
    }

    /** Rates a warp (1-5); a second rating by the same player replaces the first. */
    public CompletableFuture<Void> rate(String warpKey, UUID player, int stars) {
        int clamped = Math.max(1, Math.min(5, stars));
        Integer before = own.put(warpKey + ":" + player, clamped);
        scores.merge(warpKey, new Score(clamped, 1), (a, b) -> before == null
                ? new Score(a.sum() + b.sum(), a.count() + 1) : new Score(a.sum() - before + clamped, a.count()));
        String sql = db.type().upsert(table, List.of("name_key", "player"), List.of("name_key", "player", "stars", "rated_at"));
        return db.forPlayer(player).updateAsync(sql, warpKey, player, clamped, System.currentTimeMillis()).thenApply(n -> null);
    }

    /** Moves ratings to a new name (rename) or drops them (newKey null, delete). */
    public void moved(String oldKey, String newKey) {
        Score s = scores.remove(oldKey);
        String prefix = oldKey + ":";
        Map<String, Integer> moved = new java.util.HashMap<>();
        own.entrySet().removeIf(e -> {
            if (e.getKey().startsWith(prefix)) {
                moved.put(e.getKey().substring(prefix.length()), e.getValue());
                return true;
            }
            return false;
        });
        if (newKey == null) {
            db.updateAsync("DELETE FROM " + table + " WHERE name_key = ?", oldKey);
            return;
        }
        if (s != null) {
            scores.put(newKey, s);
        }
        moved.forEach((player, stars) -> own.put(newKey + ":" + player, stars));
        db.updateAsync("UPDATE " + table + " SET name_key = ? WHERE name_key = ?", newKey, oldKey);
    }

    /** "4.3" style average, or "-" without ratings. */
    public String format(String warpKey) {
        Score s = score(warpKey);
        return s.count() == 0 ? "-" : String.format(java.util.Locale.ROOT, "%.1f", s.average());
    }

    /** ★★★★☆ for the rounded average. */
    public String stars(String warpKey) {
        Score s = score(warpKey);
        int full = (int) Math.round(s.average());
        return "★".repeat(full) + "☆".repeat(5 - full);
    }
}
