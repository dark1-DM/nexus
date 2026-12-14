package dev.nexus.events;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code ev_runs} (one row per running or finished competition) and {@code ev_scores}. */
public final class EventStore {

    public record Run(long id, String event, String state, long startedAt, long endsAt) {
    }

    public record Score(UUID player, String name, long score) {
    }

    private final DatabaseService db;
    private final String runs;
    private final String scores;

    public EventStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.runs = db.table("ev_runs");
        this.scores = db.table("ev_scores");
        db.migrate("events", List.of(Migration.of(1, "create event tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + runs + " (id " + d.type().autoIncrementPrimaryKey() + ", event VARCHAR(40) NOT NULL, state VARCHAR(10) NOT NULL, "
                        + "started_at BIGINT NOT NULL, ends_at BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + scores + " (run BIGINT NOT NULL, player CHAR(36) NOT NULL, name VARCHAR(32) NOT NULL, score BIGINT NOT NULL, PRIMARY KEY (run, player))"))));
    }

    public long start(String event, long now, long endsAt) throws SQLException {
        return db.transaction(c -> {
            try (var st = c.prepareStatement("INSERT INTO " + runs + " (event, state, started_at, ends_at) VALUES (?, 'ACTIVE', ?, ?)", java.sql.Statement.RETURN_GENERATED_KEYS)) {
                st.setString(1, event);
                st.setLong(2, now);
                st.setLong(3, endsAt);
                st.executeUpdate();
                try (var rs = st.getGeneratedKeys()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    /** Ends a run exactly once: true only for the caller that changed ACTIVE to ENDED. */
    public boolean end(long run) throws SQLException {
        return db.update("UPDATE " + runs + " SET state = 'ENDED' WHERE id = ? AND state = 'ACTIVE'", run) == 1;
    }

    public List<Run> active() throws SQLException {
        return db.select("SELECT id, event, state, started_at, ends_at FROM " + runs + " WHERE state = 'ACTIVE'", rs -> new Run(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5)));
    }

    public Optional<Run> lastEnded(String event) throws SQLException {
        return db.selectOne("SELECT id, event, state, started_at, ends_at FROM " + runs + " WHERE event = ? AND state = 'ENDED' ORDER BY id DESC LIMIT 1",
                rs -> new Run(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5)), event);
    }

    public Optional<Long> lastStart(String event) throws SQLException {
        return db.selectOne("SELECT MAX(started_at) FROM " + runs + " WHERE event = ?", rs -> rs.getLong(1), event);
    }

    /** Adds to the stored score (flush from the in-memory totals). */
    public void set(long run, UUID player, String name, long score) throws SQLException {
        db.transaction(c -> {
            try (var st = c.prepareStatement("DELETE FROM " + scores + " WHERE run = ? AND player = ?")) {
                st.setLong(1, run);
                st.setString(2, player.toString());
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + scores + " (run, player, name, score) VALUES (?,?,?,?)")) {
                st.setLong(1, run);
                st.setString(2, player.toString());
                st.setString(3, name);
                st.setLong(4, score);
                st.executeUpdate();
            }
            return null;
        });
    }

    public List<Score> top(long run, int limit) throws SQLException {
        return db.select("SELECT player, name, score FROM " + scores + " WHERE run = ? ORDER BY score DESC, name LIMIT " + limit,
                rs -> new Score(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getLong(3)), run);
    }

    public CompletableFuture<List<Score>> topAsync(long run, int limit) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return top(run, limit);
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        });
    }
}
