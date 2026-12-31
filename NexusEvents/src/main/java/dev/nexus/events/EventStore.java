package dev.nexus.events;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code ev_runs} (one row per running or finished competition), {@code ev_scores} and {@code ev_prizes}. */
public final class EventStore {

    public record Run(long id, String event, String state, long startedAt, long endsAt) {
    }

    public record Score(UUID player, String name, long score) {
    }

    /** A prize that is owed until its money is paid and its commands were run. {@code position} 0 = participation. */
    public record Owed(long run, String event, int position, UUID player, String name, long cents, List<String> commands) {
    }

    private final DatabaseService db;
    private final String prizes;
    private final String runs;
    private final String scores;

    public EventStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.runs = db.table("ev_runs");
        this.scores = db.table("ev_scores");
        this.prizes = db.table("ev_prizes");
        db.migrate("events", List.of(Migration.of(1, "create event tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + runs + " (id " + d.type().autoIncrementPrimaryKey() + ", event VARCHAR(40) NOT NULL, state VARCHAR(10) NOT NULL, "
                        + "started_at BIGINT NOT NULL, ends_at BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + scores + " (run BIGINT NOT NULL, player CHAR(36) NOT NULL, name VARCHAR(32) NOT NULL, score BIGINT NOT NULL, PRIMARY KEY (run, player))")),
                Migration.of(2, "create owed prizes", db, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + prizes + " (run BIGINT NOT NULL, player CHAR(36) NOT NULL, event VARCHAR(40) NOT NULL, position INTEGER NOT NULL, "
                                + "name VARCHAR(32) NOT NULL, cents BIGINT NOT NULL, commands TEXT NOT NULL, paid INTEGER NOT NULL, PRIMARY KEY (run, player))"))));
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
        return end(run, List.of());
    }

    /** Ends a run and records what it owes in the same transaction, so a crash can't end a run and forget its prizes. */
    public boolean end(long run, List<Owed> owed) throws SQLException {
        return db.transaction(c -> {
            try (var st = c.prepareStatement("UPDATE " + runs + " SET state = 'ENDED' WHERE id = ? AND state = 'ACTIVE'")) {
                st.setLong(1, run);
                if (st.executeUpdate() != 1) {
                    return false;
                }
            }
            try (var st = c.prepareStatement("INSERT INTO " + prizes + " (run, player, event, position, name, cents, commands, paid) VALUES (?,?,?,?,?,?,?,0)")) {
                for (Owed o : owed) {
                    st.setLong(1, run);
                    st.setString(2, o.player().toString());
                    st.setString(3, o.event());
                    st.setInt(4, o.position());
                    st.setString(5, o.name());
                    st.setLong(6, o.cents());
                    st.setString(7, String.join("\n", o.commands()));
                    st.executeUpdate();
                }
            }
            return true;
        });
    }

    public List<Owed> owed() throws SQLException {
        return db.select("SELECT run, event, position, player, name, cents, commands FROM " + prizes + " WHERE paid = 0 ORDER BY run, position",
                rs -> new Owed(rs.getLong(1), rs.getString(2), rs.getInt(3), UUID.fromString(rs.getString(4)), rs.getString(5), rs.getLong(6),
                        rs.getString(7).isEmpty() ? List.of() : List.of(rs.getString(7).split("\n"))));
    }

    public void paid(long run, UUID player) throws SQLException {
        db.update("UPDATE " + prizes + " SET paid = 1 WHERE run = ? AND player = ?", run, player.toString());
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
