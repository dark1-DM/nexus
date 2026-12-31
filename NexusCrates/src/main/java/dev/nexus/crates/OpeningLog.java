package dev.nexus.crates;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Every crate opening, table {@code <prefix>crate_openings}. A row is written as {@code PENDING} when the key is
 * taken and set to {@code GIVEN} when the prize is handed out. A row still pending after a crash is delivered on the
 * player's next join; the change from PENDING is a conditional update, so a prize is only ever given once.
 * The rows are also the crate statistics.
 */
public final class OpeningLog {

    public static final String PENDING = "PENDING";
    public static final String GIVEN = "GIVEN";
    public static final String MISSING = "MISSING";

    /** One opening. */
    public record Entry(String id, UUID player, String playerName, String crate, String reward, String rewardName,
                        String key, long openedAt, String status) {
    }

    /** Totals for one crate. */
    public record Stats(String crate, int opens, int players, Map<String, Integer> wins, long first) {
    }

    /** A player with the number of crates they opened. */
    public record Opener(String name, int opens) {
    }

    private final DatabaseService db;
    private final String table;

    public OpeningLog(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("crate_openings");
        db.migrate("crates", List.of(
                Migration.of(1, "create crate keys table", db, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + d.table("crate_keys") + " ("
                                + "uuid CHAR(36) NOT NULL, "
                                + "crate VARCHAR(32) NOT NULL, "
                                + "amount INT NOT NULL, "
                                + "PRIMARY KEY (uuid, crate))")),
                Migration.of(2, "create crate openings log", db, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + table + " ("
                                + "id CHAR(36) NOT NULL PRIMARY KEY, "
                                + "uuid CHAR(36) NOT NULL, "
                                + "name VARCHAR(16) NOT NULL, "
                                + "crate VARCHAR(32) NOT NULL, "
                                + "reward VARCHAR(64) NOT NULL, "
                                + "reward_name VARCHAR(255) NOT NULL, "
                                + "key_type VARCHAR(16) NOT NULL, "
                                + "opened_at BIGINT NOT NULL, "
                                + "status VARCHAR(16) NOT NULL)",
                        "CREATE INDEX " + d.table("crate_openings_player") + " ON " + table + " (uuid, status)",
                        "CREATE INDEX " + d.table("crate_openings_crate") + " ON " + table + " (crate, opened_at)")),
                Migration.of(3, "pity, milestones and daily limits", db, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + d.table("crate_progress") + " ("
                                + "uuid CHAR(36) NOT NULL, "
                                + "crate VARCHAR(32) NOT NULL, "
                                + "opens INT NOT NULL, "
                                + "since_pity INT NOT NULL, "
                                + "day BIGINT NOT NULL, "
                                + "day_opens INT NOT NULL, "
                                + "PRIMARY KEY (uuid, crate))")),
                Migration.of(4, "when a crate was last opened, for cooldowns", db, d -> List.of(
                        "ALTER TABLE " + d.table("crate_progress") + " ADD COLUMN last_open BIGINT NOT NULL DEFAULT 0"))));
    }

    public CompletableFuture<Void> insert(Entry e) {
        return db.updateAsync("INSERT INTO " + table
                        + " (id, uuid, name, crate, reward, reward_name, key_type, opened_at, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                e.id(), e.player(), e.playerName(), e.crate(), e.reward(), e.rewardName(), e.key(), e.openedAt(), e.status())
                .thenApply(n -> null);
    }

    /** Moves a row from PENDING to {@code status}. True only for the caller that changed it. */
    public CompletableFuture<Boolean> settle(String id, String status) {
        return db.updateAsync("UPDATE " + table + " SET status = ? WHERE id = ? AND status = ?", status, id, PENDING)
                .thenApply(n -> n == 1);
    }

    /** Puts a GIVEN row back to PENDING (the player left before it could be handed over). */
    public CompletableFuture<Integer> reopen(String id) {
        return db.updateAsync("UPDATE " + table + " SET status = ? WHERE id = ? AND status = ?", PENDING, id, GIVEN);
    }

    /** Openings of a player that were never given, started before {@code before}. */
    public CompletableFuture<List<Entry>> pending(UUID player, long before) {
        return db.selectAsync("SELECT * FROM " + table + " WHERE uuid = ? AND status = ? AND opened_at < ? ORDER BY opened_at",
                OpeningLog::row, player, PENDING, before);
    }

    public CompletableFuture<Stats> stats(String crate) {
        return db.queryAsync(c -> {
            int opens = 0;
            int players = 0;
            long first = 0;
            try (var ps = c.prepareStatement("SELECT COUNT(*), COUNT(DISTINCT uuid), MIN(opened_at) FROM " + table + " WHERE crate = ?")) {
                DatabaseService.bind(ps, crate);
                try (var rs = ps.executeQuery()) {
                    if (rs.next()) {
                        opens = rs.getInt(1);
                        players = rs.getInt(2);
                        first = rs.getLong(3);
                    }
                }
            }
            Map<String, Integer> wins = new LinkedHashMap<>();
            try (var ps = c.prepareStatement("SELECT reward, COUNT(*) AS n FROM " + table + " WHERE crate = ? GROUP BY reward ORDER BY n DESC")) {
                DatabaseService.bind(ps, crate);
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        wins.put(rs.getString(1), rs.getInt(2));
                    }
                }
            }
            return new Stats(crate, opens, players, wins, first);
        });
    }

    /** Opens per crate, all crates. */
    public CompletableFuture<Map<String, Integer>> totals() {
        return db.selectAsync("SELECT crate, COUNT(*) FROM " + table + " GROUP BY crate",
                rs -> Map.entry(rs.getString(1), rs.getInt(2))).thenApply(rows -> {
                    Map<String, Integer> map = new LinkedHashMap<>();
                    rows.forEach(e -> map.put(e.getKey(), e.getValue()));
                    return map;
                });
    }

    public CompletableFuture<List<Opener>> topOpeners(String crate, int limit) {
        return db.selectAsync("SELECT MAX(name), COUNT(*) AS n FROM " + table + " WHERE crate = ? GROUP BY uuid ORDER BY n DESC LIMIT ?",
                rs -> new Opener(rs.getString(1), rs.getInt(2)), crate, limit);
    }

    public CompletableFuture<List<Entry>> recent(String crate, int limit) {
        return db.selectAsync("SELECT * FROM " + table + " WHERE crate = ? ORDER BY opened_at DESC LIMIT ?",
                OpeningLog::row, crate, limit);
    }

    /** Deletes delivered rows older than {@code before}. Pending rows are kept until they are delivered. */
    public CompletableFuture<Integer> purge(long before) {
        return db.updateAsync("DELETE FROM " + table + " WHERE opened_at < ? AND status <> ?", before, PENDING);
    }

    private static Entry row(java.sql.ResultSet rs) throws SQLException {
        return new Entry(rs.getString("id"), UUID.fromString(rs.getString("uuid")), rs.getString("name"),
                rs.getString("crate"), rs.getString("reward"), rs.getString("reward_name"), rs.getString("key_type"),
                rs.getLong("opened_at"), rs.getString("status"));
    }
}
