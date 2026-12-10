package dev.nexus.seasons;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/** Table {@code seasons_state}: one row per calendar key holding its start epoch, shared by every server. */
public final class SeasonRepository {

    private final DatabaseService db;
    private final String table;

    public SeasonRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("seasons_state");
        db.migrate("seasons", List.of(Migration.of(1, "create seasons state", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " (calendar VARCHAR(64) NOT NULL PRIMARY KEY, start_epoch BIGINT NOT NULL, updated_at BIGINT NOT NULL)"))));
    }

    public Optional<Long> load(String calendar) throws SQLException {
        return db.selectOne("SELECT start_epoch FROM " + table + " WHERE calendar = ?", rs -> rs.getLong(1), calendar);
    }

    /** Stores the start epoch only when none exists yet. Returns the epoch that is stored afterwards. */
    public long initIfMissing(String calendar, long epoch) throws SQLException {
        return db.transaction(c -> {
            try (var st = c.prepareStatement("SELECT start_epoch FROM " + table + " WHERE calendar = ?")) {
                st.setString(1, calendar);
                try (var rs = st.executeQuery()) {
                    if (rs.next()) {
                        return rs.getLong(1);
                    }
                }
            }
            try (var st = c.prepareStatement("INSERT INTO " + table + " (calendar, start_epoch, updated_at) VALUES (?,?,?)")) {
                st.setString(1, calendar);
                st.setLong(2, epoch);
                st.setLong(3, System.currentTimeMillis());
                st.executeUpdate();
            } catch (SQLException e) {
                // another server inserted first: use theirs
                try (var st2 = c.prepareStatement("SELECT start_epoch FROM " + table + " WHERE calendar = ?")) {
                    st2.setString(1, calendar);
                    try (var rs = st2.executeQuery()) {
                        if (rs.next()) {
                            return rs.getLong(1);
                        }
                    }
                }
                throw e;
            }
            return epoch;
        });
    }

    public void save(String calendar, long epoch) throws SQLException {
        db.transaction(c -> {
            try (var st = c.prepareStatement("DELETE FROM " + table + " WHERE calendar = ?")) {
                st.setString(1, calendar);
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + table + " (calendar, start_epoch, updated_at) VALUES (?,?,?)")) {
                st.setString(1, calendar);
                st.setLong(2, epoch);
                st.setLong(3, System.currentTimeMillis());
                st.executeUpdate();
            }
            return null;
        });
    }
}
