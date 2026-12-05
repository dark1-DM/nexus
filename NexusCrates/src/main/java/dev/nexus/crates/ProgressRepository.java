package dev.nexus.crates;

import dev.nexus.core.database.DatabaseService;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Per-player crate progress (Stage 5): table {@code <prefix>crate_progress}, created by OpeningLog's migration 3. */
public final class ProgressRepository {

    /** Openings so far, openings since the last pity prize, and openings on {@code day} (epoch day). */
    public record Progress(int opens, int sincePity, long day, int dayOpens) {
        public static final Progress NONE = new Progress(0, 0, 0, 0);

        /** Openings today (0 when {@code day} is a different day). */
        public int today(long currentDay) {
            return day == currentDay ? dayOpens : 0;
        }

        public Progress opened(boolean pityPrize, long currentDay) {
            return new Progress(opens + 1, pityPrize ? 0 : sincePity + 1, currentDay,
                    (day == currentDay ? dayOpens : 0) + 1);
        }
    }

    private final DatabaseService db;
    private final String table;

    public ProgressRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("crate_progress");
    }

    public CompletableFuture<Map<String, Progress>> load(UUID uuid) {
        return db.forPlayer(uuid).selectAsync("SELECT crate, opens, since_pity, day, day_opens FROM " + table
                        + " WHERE uuid = ?", rs -> Map.entry(rs.getString("crate"), new Progress(rs.getInt("opens"),
                        rs.getInt("since_pity"), rs.getLong("day"), rs.getInt("day_opens"))), uuid)
                .thenApply(rows -> {
                    Map<String, Progress> map = new HashMap<>();
                    rows.forEach(e -> map.put(e.getKey(), e.getValue()));
                    return map;
                });
    }

    /** Writes the progress (in the player's database lane, so writes stay in order). */
    public CompletableFuture<Void> save(UUID uuid, String crate, Progress p) {
        String sql = db.type().upsert(table, List.of("uuid", "crate"),
                List.of("uuid", "crate", "opens", "since_pity", "day", "day_opens"));
        return db.forPlayer(uuid).updateAsync(sql, uuid, crate, p.opens(), p.sincePity(), p.day(), p.dayOpens())
                .thenApply(n -> null);
    }
}
