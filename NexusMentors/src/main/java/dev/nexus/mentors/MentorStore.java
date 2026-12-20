package dev.nexus.mentors;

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
 * Tables {@code mentors_profiles}, {@code mentors_requests} (the queue), {@code mentors_pairs}, {@code mentors_milestones} (the primary key is
 * mentee + milestone, so a milestone is paid once per new player however often the mentor changes), {@code mentors_progress} and
 * {@code mentors_reports}.
 */
public final class MentorStore {

    public record Profile(UUID player, String name, String state, long since, boolean accepting) {
    }

    public record Request(UUID mentee, String name, long createdAt) {
    }

    public record Owed(UUID mentee, String menteeName, String milestone) {
    }

    private final DatabaseService db;
    private final String profiles;
    private final String requests;
    private final String pairs;
    private final String milestones;
    private final String progress;
    private final String reports;

    public MentorStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.profiles = db.table("mentors_profiles");
        this.requests = db.table("mentors_requests");
        this.pairs = db.table("mentors_pairs");
        this.milestones = db.table("mentors_milestones");
        this.progress = db.table("mentors_progress");
        this.reports = db.table("mentors_reports");
        db.migrate("mentors", List.of(Migration.of(1, "create mentor tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + profiles + " (player CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(32) NOT NULL, state VARCHAR(10) NOT NULL, since BIGINT NOT NULL, accepting INT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + requests + " (mentee CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(32) NOT NULL, created_at BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + pairs + " (id CHAR(24) NOT NULL PRIMARY KEY, mentor CHAR(36) NOT NULL, mentor_name VARCHAR(32) NOT NULL, mentee CHAR(36) NOT NULL, "
                        + "mentee_name VARCHAR(32) NOT NULL, started BIGINT NOT NULL, ended BIGINT, reason VARCHAR(12), base_playtime BIGINT NOT NULL)",
                "CREATE INDEX " + d.table("idx_mentors_pairs_mentee") + " ON " + pairs + " (mentee)",
                "CREATE INDEX " + d.table("idx_mentors_pairs_mentor") + " ON " + pairs + " (mentor)",
                "CREATE TABLE IF NOT EXISTS " + milestones + " (mentee CHAR(36) NOT NULL, milestone VARCHAR(48) NOT NULL, mentor CHAR(36) NOT NULL, mentee_name VARCHAR(32) NOT NULL, "
                        + "reached_at BIGINT NOT NULL, mentor_paid INT NOT NULL, PRIMARY KEY (mentee, milestone))",
                "CREATE TABLE IF NOT EXISTS " + progress + " (pair CHAR(24) NOT NULL, milestone VARCHAR(48) NOT NULL, amount INT NOT NULL, PRIMARY KEY (pair, milestone))",
                "CREATE TABLE IF NOT EXISTS " + reports + " (id CHAR(24) NOT NULL PRIMARY KEY, reporter CHAR(36) NOT NULL, reporter_name VARCHAR(32) NOT NULL, text VARCHAR(400) NOT NULL, created_at BIGINT NOT NULL)"))));
    }

    // ---- profiles ----

    public CompletableFuture<Optional<Profile>> profile(UUID player) {
        return db.selectOneAsync("SELECT name, state, since, accepting FROM " + profiles + " WHERE player = ?", rs -> new Profile(player, rs.getString(1), rs.getString(2), rs.getLong(3), rs.getInt(4) == 1), player.toString());
    }

    public CompletableFuture<Void> saveProfile(Profile p) {
        return db.transactionAsync(c -> {
            try (var st = c.prepareStatement("DELETE FROM " + profiles + " WHERE player = ?")) {
                st.setString(1, p.player().toString());
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + profiles + " (player, name, state, since, accepting) VALUES (?,?,?,?,?)")) {
                st.setString(1, p.player().toString());
                st.setString(2, p.name());
                st.setString(3, p.state());
                st.setLong(4, p.since());
                st.setInt(5, p.accepting() ? 1 : 0);
                st.executeUpdate();
            }
            return (Void) null;
        });
    }

    public CompletableFuture<Integer> setAccepting(UUID player, boolean accepting) {
        return db.updateAsync("UPDATE " + profiles + " SET accepting = ? WHERE player = ?", accepting ? 1 : 0, player.toString());
    }

    public CompletableFuture<Integer> setState(UUID player, String state) {
        return db.updateAsync("UPDATE " + profiles + " SET state = ? WHERE player = ?", state, player.toString());
    }

    public CompletableFuture<List<Profile>> profiles(String state) {
        return db.selectAsync("SELECT player, name, state, since, accepting FROM " + profiles + " WHERE state = ? ORDER BY name",
                rs -> new Profile(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getInt(5) == 1), state);
    }

    // ---- queue ----

    public CompletableFuture<Integer> enqueue(UUID mentee, String name, long now, int maxQueue) {
        return db.transactionAsync(c -> {
            if (count(c, "SELECT COUNT(*) FROM " + requests) >= maxQueue) {
                return -1;
            }
            try (var st = c.prepareStatement("DELETE FROM " + requests + " WHERE mentee = ?")) {
                st.setString(1, mentee.toString());
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + requests + " (mentee, name, created_at) VALUES (?,?,?)")) {
                st.setString(1, mentee.toString());
                st.setString(2, name);
                st.setLong(3, now);
                return st.executeUpdate();
            }
        });
    }

    public CompletableFuture<Integer> dequeue(UUID mentee) {
        return db.updateAsync("DELETE FROM " + requests + " WHERE mentee = ?", mentee.toString());
    }

    public CompletableFuture<Optional<Request>> request(UUID mentee, long notBefore) {
        return db.selectOneAsync("SELECT name, created_at FROM " + requests + " WHERE mentee = ? AND created_at >= ?", rs -> new Request(mentee, rs.getString(1), rs.getLong(2)), mentee.toString(), notBefore);
    }

    public CompletableFuture<List<Request>> queue(long notBefore) {
        return db.selectAsync("SELECT mentee, name, created_at FROM " + requests + " WHERE created_at >= ? ORDER BY created_at", rs -> new Request(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getLong(3)), notBefore);
    }

    public CompletableFuture<Integer> purgeQueue(long before) {
        return db.updateAsync("DELETE FROM " + requests + " WHERE created_at < ?", before);
    }

    // ---- pairs ----

    private int count(Connection c, String sql, Object... params) throws SQLException {
        try (var st = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                st.setObject(i + 1, params[i]);
            }
            try (var rs = st.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public enum Match { OK, MENTEE_TAKEN, MENTOR_FULL, BEFORE, NOT_QUEUED }

    public record Matched(Match result, Pair pair) {
    }

    /** Creates the pair if the mentee has no mentor, the mentor has room and they were never paired before. The queue entry goes in the same transaction. */
    public CompletableFuture<Matched> match(UUID mentor, String mentorName, UUID mentee, String menteeName, long now, long basePlaytime, int maxMentees, boolean needQueued) {
        return db.transactionAsync(c -> {
            if (needQueued && count(c, "SELECT COUNT(*) FROM " + requests + " WHERE mentee = ?", mentee.toString()) == 0) {
                return new Matched(Match.NOT_QUEUED, null);
            }
            if (count(c, "SELECT COUNT(*) FROM " + pairs + " WHERE mentee = ? AND ended IS NULL", mentee.toString()) > 0) {
                return new Matched(Match.MENTEE_TAKEN, null);
            }
            if (count(c, "SELECT COUNT(*) FROM " + pairs + " WHERE mentor = ? AND ended IS NULL", mentor.toString()) >= maxMentees) {
                return new Matched(Match.MENTOR_FULL, null);
            }
            if (count(c, "SELECT COUNT(*) FROM " + pairs + " WHERE mentor = ? AND mentee = ?", mentor.toString(), mentee.toString()) > 0) {
                return new Matched(Match.BEFORE, null);
            }
            String id = UUID.randomUUID().toString().replace("-", "").substring(0, 24);
            try (var st = c.prepareStatement("INSERT INTO " + pairs + " (id, mentor, mentor_name, mentee, mentee_name, started, base_playtime) VALUES (?,?,?,?,?,?,?)")) {
                st.setString(1, id);
                st.setString(2, mentor.toString());
                st.setString(3, mentorName);
                st.setString(4, mentee.toString());
                st.setString(5, menteeName);
                st.setLong(6, now);
                st.setLong(7, basePlaytime);
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("DELETE FROM " + requests + " WHERE mentee = ?")) {
                st.setString(1, mentee.toString());
                st.executeUpdate();
            }
            return new Matched(Match.OK, new Pair(id, mentor, mentorName, mentee, menteeName, now, basePlaytime));
        });
    }

    public CompletableFuture<List<Pair>> activePairsOf(UUID player) {
        return db.selectAsync("SELECT id, mentor, mentor_name, mentee, mentee_name, started, base_playtime FROM " + pairs + " WHERE ended IS NULL AND (mentor = ? OR mentee = ?)", rs ->
                new Pair(rs.getString(1), UUID.fromString(rs.getString(2)), rs.getString(3), UUID.fromString(rs.getString(4)), rs.getString(5), rs.getLong(6), rs.getLong(7)), player.toString(), player.toString());
    }

    public CompletableFuture<Integer> end(String pairId, String reason, long now) {
        return db.updateAsync("UPDATE " + pairs + " SET ended = ?, reason = ? WHERE id = ? AND ended IS NULL", now, reason, pairId);
    }

    public CompletableFuture<Integer> activeCount() {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + pairs + " WHERE ended IS NULL", rs -> rs.getInt(1)).thenApply(o -> o.orElse(0));
    }

    // ---- milestones ----

    public enum Reached { NEW_PAID, NEW_CAPPED, ALREADY }

    /** Records the milestone for the mentee once. The mentor's share is marked as payable unless the mentor hit the daily cap. */
    public CompletableFuture<Reached> reach(Pair pair, String milestone, long now, long dayStart, int mentorCap) {
        return db.transactionAsync(c -> {
            if (count(c, "SELECT COUNT(*) FROM " + milestones + " WHERE mentee = ? AND milestone = ?", pair.mentee().toString(), milestone) > 0) {
                return Reached.ALREADY;
            }
            boolean capped = count(c, "SELECT COUNT(*) FROM " + milestones + " WHERE mentor = ? AND reached_at >= ? AND mentor_paid <> 2", pair.mentor().toString(), dayStart) >= mentorCap;
            try (var st = c.prepareStatement("INSERT INTO " + milestones + " (mentee, milestone, mentor, mentee_name, reached_at, mentor_paid) VALUES (?,?,?,?,?,?)")) {
                st.setString(1, pair.mentee().toString());
                st.setString(2, milestone);
                st.setString(3, pair.mentor().toString());
                st.setString(4, pair.menteeName());
                st.setLong(5, now);
                st.setInt(6, capped ? 2 : 0); // 0 = owed to the mentor, 1 = paid, 2 = over the daily cap
                st.executeUpdate();
            }
            return capped ? Reached.NEW_CAPPED : Reached.NEW_PAID;
        });
    }

    public CompletableFuture<Boolean> reached(UUID mentee, String milestone) {
        return db.selectOneAsync("SELECT 1 FROM " + milestones + " WHERE mentee = ? AND milestone = ?", rs -> 1, mentee.toString(), milestone).thenApply(Optional::isPresent);
    }

    public CompletableFuture<List<String>> reachedOf(UUID mentee) {
        return db.selectAsync("SELECT milestone FROM " + milestones + " WHERE mentee = ?", rs -> rs.getString(1), mentee.toString());
    }

    /** Takes what the mentor is owed: every row is flipped to paid by its own guarded UPDATE, so each is handed out once. */
    public CompletableFuture<List<Owed>> claimOwed(UUID mentor) {
        return db.transactionAsync(c -> {
            List<Owed> rows = new ArrayList<>();
            try (var st = c.prepareStatement("SELECT mentee, mentee_name, milestone FROM " + milestones + " WHERE mentor = ? AND mentor_paid = 0")) {
                st.setString(1, mentor.toString());
                try (var rs = st.executeQuery()) {
                    while (rs.next()) {
                        rows.add(new Owed(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3)));
                    }
                }
            }
            List<Owed> won = new ArrayList<>();
            for (Owed o : rows) {
                try (var st = c.prepareStatement("UPDATE " + milestones + " SET mentor_paid = 1 WHERE mentee = ? AND milestone = ? AND mentor_paid = 0")) {
                    st.setString(1, o.mentee().toString());
                    st.setString(2, o.milestone());
                    if (st.executeUpdate() == 1) {
                        won.add(o);
                    }
                }
            }
            return won;
        });
    }

    // ---- progress counters ----

    public CompletableFuture<java.util.Map<String, Integer>> counters(String pairId) {
        return db.selectAsync("SELECT milestone, amount FROM " + progress + " WHERE pair = ?", rs -> new Object[]{rs.getString(1), rs.getInt(2)}, pairId).thenApply(list -> {
            java.util.Map<String, Integer> m = new java.util.HashMap<>();
            for (Object[] o : list) {
                m.put((String) o[0], (Integer) o[1]);
            }
            return m;
        });
    }

    public CompletableFuture<Void> saveCounter(String pairId, String milestone, int amount) {
        return db.transactionAsync(c -> {
            try (var st = c.prepareStatement("DELETE FROM " + progress + " WHERE pair = ? AND milestone = ?")) {
                st.setString(1, pairId);
                st.setString(2, milestone);
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + progress + " (pair, milestone, amount) VALUES (?,?,?)")) {
                st.setString(1, pairId);
                st.setString(2, milestone);
                st.setInt(3, amount);
                st.executeUpdate();
            }
            return (Void) null;
        });
    }

    // ---- reports ----

    public CompletableFuture<Integer> report(UUID reporter, String name, String text, long now) {
        String id = UUID.randomUUID().toString().replace("-", "").substring(0, 24);
        return db.updateAsync("INSERT INTO " + reports + " (id, reporter, reporter_name, text, created_at) VALUES (?,?,?,?,?)", id, reporter.toString(), name, text.length() > 400 ? text.substring(0, 400) : text, now);
    }

    public CompletableFuture<Integer> reportCount() {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + reports, rs -> rs.getInt(1)).thenApply(o -> o.orElse(0));
    }
}
