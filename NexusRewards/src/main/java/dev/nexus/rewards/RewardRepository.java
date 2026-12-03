package dev.nexus.rewards;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Tables {@code <prefix>reward_streaks} (daily streak, AFK-free playtime), {@code <prefix>reward_claims}
 * (playtime, rank, weekly and monthly rewards), {@code <prefix>reward_history} (every claim) and
 * {@code <prefix>reward_ip_claims} (daily claims per hashed IP address per day, for the anti-exploit limit).
 */
public final class RewardRepository {

    /** One claimed reward in the history. */
    public record HistoryEntry(String reward, String name, long time) {
    }

    private final DatabaseService db;
    private final String streaks;
    private final String claims;
    private final String history;
    private final String ipClaims;

    public RewardRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.streaks = db.table("reward_streaks");
        this.claims = db.table("reward_claims");
        this.history = db.table("reward_history");
        this.ipClaims = db.table("reward_ip_claims");
        db.migrate("rewards", List.of(Migration.of(1, "create reward tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + streaks + " ("
                        + "uuid CHAR(36) NOT NULL PRIMARY KEY, "
                        + "streak INT NOT NULL, "
                        + "best INT NOT NULL, "
                        + "total INT NOT NULL, "
                        + "last_claim BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + claims + " ("
                        + "uuid CHAR(36) NOT NULL, "
                        + "reward VARCHAR(64) NOT NULL, "
                        + "last_claim BIGINT NOT NULL, "
                        + "times INT NOT NULL, "
                        + "PRIMARY KEY (uuid, reward))")),
                Migration.of(2, "AFK-free playtime, claim history and per-IP daily claims", db, d -> List.of(
                        "ALTER TABLE " + streaks + " ADD COLUMN active_seconds BIGINT NOT NULL DEFAULT -1",
                        "CREATE TABLE IF NOT EXISTS " + history + " ("
                                + "id " + d.type().autoIncrementPrimaryKey() + ", "
                                + "uuid CHAR(36) NOT NULL, "
                                + "reward VARCHAR(80) NOT NULL, "
                                + "name VARCHAR(160) NOT NULL, "
                                + "claimed_at BIGINT NOT NULL)",
                        "CREATE INDEX " + d.table("reward_history_idx") + " ON " + history + " (uuid, claimed_at)",
                        "CREATE TABLE IF NOT EXISTS " + ipClaims + " ("
                                + "ip_hash CHAR(64) NOT NULL, "
                                + "day BIGINT NOT NULL, "
                                + "claims INT NOT NULL, "
                                + "PRIMARY KEY (ip_hash, day))"))));
    }

    public CompletableFuture<PlayerRewards> load(UUID uuid) {
        return db.forPlayer(uuid).queryAsync(conn -> {
            PlayerRewards data = new PlayerRewards();
            try (var ps = conn.prepareStatement("SELECT streak, best, total, last_claim, active_seconds FROM " + streaks
                    + " WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (var rs = ps.executeQuery()) {
                    if (rs.next()) {
                        data.streak = rs.getInt(1);
                        data.best = rs.getInt(2);
                        data.total = rs.getInt(3);
                        data.lastDaily = rs.getLong(4);
                        data.activeSeconds = rs.getLong(5);
                    }
                }
            }
            Map<String, PlayerRewards.Claim> map = new HashMap<>();
            try (var ps = conn.prepareStatement("SELECT reward, last_claim, times FROM " + claims + " WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        map.put(rs.getString(1), new PlayerRewards.Claim(rs.getLong(2), rs.getInt(3)));
                    }
                }
            }
            data.claims.putAll(map);
            return data;
        });
    }

    public CompletableFuture<Void> saveStreak(UUID uuid, PlayerRewards d) {
        String sql = db.type().upsert(streaks, List.of("uuid"),
                List.of("uuid", "streak", "best", "total", "last_claim", "active_seconds"));
        return db.forPlayer(uuid).updateAsync(sql, uuid, d.streak, d.best, d.total, d.lastDaily, d.activeSeconds).thenApply(n -> null);
    }

    public CompletableFuture<Void> saveClaim(UUID uuid, String reward, PlayerRewards.Claim c) {
        String sql = db.type().upsert(claims, List.of("uuid", "reward"), List.of("uuid", "reward", "last_claim", "times"));
        return db.forPlayer(uuid).updateAsync(sql, uuid, reward, c.lastClaim(), c.times()).thenApply(n -> null);
    }

    public CompletableFuture<Void> addHistory(UUID uuid, String reward, String name, long time) {
        String clipped = name.length() > 160 ? name.substring(0, 160) : name;
        return db.forPlayer(uuid).updateAsync("INSERT INTO " + history + " (uuid, reward, name, claimed_at) VALUES (?, ?, ?, ?)",
                uuid, reward.length() > 80 ? reward.substring(0, 80) : reward, clipped, time).thenApply(n -> null);
    }

    /** A player's latest claims, newest first. */
    public CompletableFuture<List<HistoryEntry>> history(UUID uuid, int limit) {
        return db.forPlayer(uuid).selectAsync("SELECT reward, name, claimed_at FROM " + history + " WHERE uuid = ? ORDER BY claimed_at DESC, id DESC LIMIT "
                + Math.max(1, limit), rs -> new HistoryEntry(rs.getString(1), rs.getString(2), rs.getLong(3)), uuid);
    }

    public CompletableFuture<Integer> ipClaims(String ipHash, long day) {
        return db.selectOneAsync("SELECT claims FROM " + ipClaims + " WHERE ip_hash = ? AND day = ?",
                rs -> rs.getInt(1), ipHash, day).thenApply(o -> o.orElse(0));
    }

    public CompletableFuture<Void> saveIpClaims(String ipHash, long day, int count) {
        String sql = db.type().upsert(ipClaims, List.of("ip_hash", "day"), List.of("ip_hash", "day", "claims"));
        return db.updateAsync(sql, ipHash, day, count).thenApply(n -> null);
    }

    public CompletableFuture<Void> reset(UUID uuid) {
        return db.forPlayer(uuid).runAsync(conn -> {
            for (String t : List.of(streaks, claims, history)) {
                try (var ps = conn.prepareStatement("DELETE FROM " + t + " WHERE uuid = ?")) {
                    ps.setString(1, uuid.toString());
                    ps.executeUpdate();
                }
            }
        });
    }
}
