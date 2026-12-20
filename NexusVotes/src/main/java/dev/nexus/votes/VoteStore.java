package dev.nexus.votes;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Tables {@code votes_queue} (every vote that arrived), {@code votes_stats} (totals per player; the row of the zero UUID is the server counter),
 * {@code votes_streaks} and {@code votes_goals} (goals already reached in a month).
 */
public final class VoteStore {

    public static final UUID SERVER = new UUID(0, 0);

    public record Stats(UUID owner, String name, int total, String monthKey, int monthCount, long lastVote) {
    }

    public record Streak(int current, int best, long lastDay) {
    }

    public record Queued(String id, String service, String address, long votedAt) {
    }

    private final DatabaseService db;
    private final String queue;
    private final String stats;
    private final String streaks;
    private final String goals;

    public VoteStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.queue = db.table("votes_queue");
        this.stats = db.table("votes_stats");
        this.streaks = db.table("votes_streaks");
        this.goals = db.table("votes_goals");
        db.migrate("votes", List.of(Migration.of(1, "create vote tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + queue + " (id CHAR(40) NOT NULL PRIMARY KEY, username VARCHAR(32) NOT NULL, service VARCHAR(64) NOT NULL, "
                        + "address VARCHAR(64) NOT NULL, voted_at BIGINT NOT NULL, received_at BIGINT NOT NULL, state VARCHAR(12) NOT NULL, owner CHAR(36), paid_at BIGINT)",
                "CREATE INDEX " + d.table("idx_votes_queue_user") + " ON " + queue + " (state, username)",
                "CREATE TABLE IF NOT EXISTS " + stats + " (owner CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(32) NOT NULL, total INT NOT NULL, "
                        + "month_key VARCHAR(7) NOT NULL, month_count INT NOT NULL, last_vote BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + streaks + " (owner CHAR(36) NOT NULL PRIMARY KEY, streak INT NOT NULL, best INT NOT NULL, last_day BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + goals + " (period VARCHAR(7) NOT NULL, goal INT NOT NULL, reached_at BIGINT NOT NULL, PRIMARY KEY (period, goal))"))));
    }

    // ---- queue ----

    /** Adds a vote; false when this id was seen before (a resend). */
    public CompletableFuture<Boolean> enqueue(Vote v, long now) {
        return db.transactionAsync(c -> {
            try (var st = c.prepareStatement("SELECT 1 FROM " + queue + " WHERE id = ?")) {
                st.setString(1, v.id());
                try (var rs = st.executeQuery()) {
                    if (rs.next()) {
                        return false;
                    }
                }
            }
            try (var st = c.prepareStatement("INSERT INTO " + queue + " (id, username, service, address, voted_at, received_at, state) VALUES (?,?,?,?,?,?,'QUEUED')")) {
                st.setString(1, v.id());
                st.setString(2, v.username());
                st.setString(3, v.service());
                st.setString(4, v.address());
                st.setLong(5, v.votedAt());
                st.setLong(6, now);
                st.executeUpdate();
                return true;
            }
        });
    }

    public CompletableFuture<Integer> queuedFor(String username) {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + queue + " WHERE state = 'QUEUED' AND LOWER(username) = ?", rs -> rs.getInt(1), username.toLowerCase(java.util.Locale.ROOT))
                .thenApply(o -> o.orElse(0));
    }

    public CompletableFuture<Integer> queuedTotal() {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + queue + " WHERE state = 'QUEUED'", rs -> rs.getInt(1)).thenApply(o -> o.orElse(0));
    }

    public CompletableFuture<Integer> purge(long receivedBefore) {
        return db.updateAsync("UPDATE " + queue + " SET state = 'EXPIRED' WHERE state = 'QUEUED' AND received_at < ?", receivedBefore);
    }

    public CompletableFuture<Integer> count(String state) {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + queue + " WHERE state = ?", rs -> rs.getInt(1), state).thenApply(o -> o.orElse(0));
    }

    List<Queued> pending(Connection c, String username) throws SQLException {
        List<Queued> out = new ArrayList<>();
        try (var st = c.prepareStatement("SELECT id, service, address, voted_at FROM " + queue + " WHERE state = 'QUEUED' AND LOWER(username) = ? ORDER BY voted_at")) {
            st.setString(1, username.toLowerCase(java.util.Locale.ROOT));
            try (var rs = st.executeQuery()) {
                while (rs.next()) {
                    out.add(new Queued(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4)));
                }
            }
        }
        return out;
    }

    /** Moves a queued vote to {@code state}; true only for the call that did it. */
    boolean settle(Connection c, String id, String state, UUID owner, long now) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + queue + " SET state = ?, owner = ?, paid_at = ? WHERE id = ? AND state = 'QUEUED'")) {
            st.setString(1, state);
            st.setString(2, owner.toString());
            st.setLong(3, now);
            st.setString(4, id);
            return st.executeUpdate() == 1;
        }
    }

    int paidFromAddress(Connection c, String address, long since) throws SQLException {
        try (var st = c.prepareStatement("SELECT COUNT(*) FROM " + queue + " WHERE state = 'PAID' AND address = ? AND paid_at >= ?")) {
            st.setString(1, address);
            st.setLong(2, since);
            try (var rs = st.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    // ---- stats ----

    /** Adds one to the totals of {@code owner} and returns the new row. */
    Stats bump(Connection c, UUID owner, String name, String monthKey, long at) throws SQLException {
        Stats old = stats(c, owner);
        int total = 1;
        int month = 1;
        if (old != null) {
            total = old.total() + 1;
            month = old.monthKey().equals(monthKey) ? old.monthCount() + 1 : 1;
            try (var st = c.prepareStatement("UPDATE " + stats + " SET name = ?, total = ?, month_key = ?, month_count = ?, last_vote = ? WHERE owner = ?")) {
                st.setString(1, name);
                st.setInt(2, total);
                st.setString(3, monthKey);
                st.setInt(4, month);
                st.setLong(5, Math.max(at, old.lastVote()));
                st.setString(6, owner.toString());
                st.executeUpdate();
            }
        } else {
            try (var st = c.prepareStatement("INSERT INTO " + stats + " (owner, name, total, month_key, month_count, last_vote) VALUES (?,?,?,?,?,?)")) {
                st.setString(1, owner.toString());
                st.setString(2, name);
                st.setInt(3, 1);
                st.setString(4, monthKey);
                st.setInt(5, 1);
                st.setLong(6, at);
                st.executeUpdate();
            }
        }
        return new Stats(owner, name, total, monthKey, month, Math.max(at, old == null ? 0 : old.lastVote()));
    }

    Stats stats(Connection c, UUID owner) throws SQLException {
        try (var st = c.prepareStatement("SELECT name, total, month_key, month_count, last_vote FROM " + stats + " WHERE owner = ?")) {
            st.setString(1, owner.toString());
            try (var rs = st.executeQuery()) {
                return rs.next() ? new Stats(owner, rs.getString(1), rs.getInt(2), rs.getString(3), rs.getInt(4), rs.getLong(5)) : null;
            }
        }
    }

    public CompletableFuture<Optional<Stats>> stats(UUID owner) {
        return db.selectOneAsync("SELECT name, total, month_key, month_count, last_vote FROM " + stats + " WHERE owner = ?",
                rs -> new Stats(owner, rs.getString(1), rs.getInt(2), rs.getString(3), rs.getInt(4), rs.getLong(5)), owner.toString());
    }

    public CompletableFuture<List<Stats>> top(String monthKey, int n) {
        return db.selectAsync("SELECT owner, name, total, month_key, month_count, last_vote FROM " + stats + " WHERE owner <> ? AND month_key = ? ORDER BY month_count DESC, name LIMIT " + Math.max(1, n),
                rs -> new Stats(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getInt(5), rs.getLong(6)), SERVER.toString(), monthKey);
    }

    // ---- streaks ----

    Streak streak(Connection c, UUID owner) throws SQLException {
        try (var st = c.prepareStatement("SELECT streak, best, last_day FROM " + streaks + " WHERE owner = ?")) {
            st.setString(1, owner.toString());
            try (var rs = st.executeQuery()) {
                return rs.next() ? new Streak(rs.getInt(1), rs.getInt(2), rs.getLong(3)) : null;
            }
        }
    }

    void putStreak(Connection c, UUID owner, Streak s, boolean exists) throws SQLException {
        String sql = exists ? "UPDATE " + streaks + " SET streak = ?, best = ?, last_day = ? WHERE owner = ?"
                : "INSERT INTO " + streaks + " (streak, best, last_day, owner) VALUES (?,?,?,?)";
        try (var st = c.prepareStatement(sql)) {
            st.setInt(1, s.current());
            st.setInt(2, s.best());
            st.setLong(3, s.lastDay());
            st.setString(4, owner.toString());
            st.executeUpdate();
        }
    }

    public CompletableFuture<Optional<Streak>> streak(UUID owner) {
        return db.selectOneAsync("SELECT streak, best, last_day FROM " + streaks + " WHERE owner = ?", rs -> new Streak(rs.getInt(1), rs.getInt(2), rs.getLong(3)), owner.toString());
    }

    // ---- goals ----

    /** True for the call that records the goal (it is the one that pays it out). */
    boolean reach(Connection c, String period, int goal, long now) throws SQLException {
        try (var st = c.prepareStatement("SELECT 1 FROM " + goals + " WHERE period = ? AND goal = ?")) {
            st.setString(1, period);
            st.setInt(2, goal);
            try (var rs = st.executeQuery()) {
                if (rs.next()) {
                    return false;
                }
            }
        }
        try (var st = c.prepareStatement("INSERT INTO " + goals + " (period, goal, reached_at) VALUES (?,?,?)")) {
            st.setString(1, period);
            st.setInt(2, goal);
            st.setLong(3, now);
            st.executeUpdate();
        }
        return true;
    }

    DatabaseService db() {
        return db;
    }
}
