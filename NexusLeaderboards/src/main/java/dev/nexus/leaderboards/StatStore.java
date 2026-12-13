package dev.nexus.leaderboards;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Table {@code lb_stats}: one row per player. Counters change with single UPDATE statements, so no event is lost or counted twice. */
public final class StatStore {

    private final DatabaseService db;
    private final String table;

    public StatStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("lb_stats");
        db.migrate("leaderboards", List.of(Migration.of(1, "create player stats", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " (uuid CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(16) NOT NULL, "
                        + "kills INT NOT NULL, deaths INT NOT NULL, streak INT NOT NULL, best_streak INT NOT NULL, updated_at BIGINT NOT NULL)",
                "CREATE INDEX " + d.table("idx_lb_stats_kills") + " ON " + table + " (kills)",
                "CREATE INDEX " + d.table("idx_lb_stats_deaths") + " ON " + table + " (deaths)",
                "CREATE INDEX " + d.table("idx_lb_stats_best") + " ON " + table + " (best_streak)"))));
    }

    public String table() {
        return table;
    }

    private void ensure(Connection c, UUID id, String name, long now) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + table + " SET name = ? WHERE uuid = ?")) {
            st.setString(1, name);
            st.setString(2, id.toString());
            if (st.executeUpdate() > 0) {
                return;
            }
        }
        try (var st = c.prepareStatement("INSERT INTO " + table + " (uuid, name, kills, deaths, streak, best_streak, updated_at) VALUES (?,?,0,0,0,0,?)")) {
            st.setString(1, id.toString());
            st.setString(2, name);
            st.setLong(3, now);
            st.executeUpdate();
        }
    }

    private Stats read(Connection c, UUID id) throws SQLException {
        try (var st = c.prepareStatement("SELECT kills, deaths, streak, best_streak FROM " + table + " WHERE uuid = ?")) {
            st.setString(1, id.toString());
            try (var rs = st.executeQuery()) {
                return rs.next() ? new Stats(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getInt(4)) : Stats.ZERO;
            }
        }
    }

    /** Makes sure the player has a row (keeping the name current) and returns their counters. */
    public CompletableFuture<Stats> load(UUID id, String name) {
        return db.transactionAsync(c -> {
            ensure(c, id, name, System.currentTimeMillis());
            return read(c, id);
        });
    }

    /** One kill: kills and the streak go up by one, the best streak follows. best_streak is set before streak on purpose (MySQL reads left to right). */
    public CompletableFuture<Stats> kill(UUID id, String name) {
        return db.transactionAsync(c -> {
            long now = System.currentTimeMillis();
            ensure(c, id, name, now);
            try (var st = c.prepareStatement("UPDATE " + table + " SET kills = kills + 1, "
                    + "best_streak = CASE WHEN streak + 1 > best_streak THEN streak + 1 ELSE best_streak END, "
                    + "streak = streak + 1, updated_at = ? WHERE uuid = ?")) {
                st.setLong(1, now);
                st.setString(2, id.toString());
                st.executeUpdate();
            }
            return read(c, id);
        });
    }

    /** One death: deaths go up by one and the streak ends. */
    public CompletableFuture<Stats> death(UUID id, String name) {
        return db.transactionAsync(c -> {
            long now = System.currentTimeMillis();
            ensure(c, id, name, now);
            try (var st = c.prepareStatement("UPDATE " + table + " SET deaths = deaths + 1, streak = 0, updated_at = ? WHERE uuid = ?")) {
                st.setLong(1, now);
                st.setString(2, id.toString());
                st.executeUpdate();
            }
            return read(c, id);
        });
    }

    public CompletableFuture<Void> reset(UUID id) {
        return db.updateAsync("UPDATE " + table + " SET kills = 0, deaths = 0, streak = 0, best_streak = 0 WHERE uuid = ?", id.toString())
                .thenApply(n -> null);
    }

    public CompletableFuture<Void> resetAll() {
        return db.updateAsync("UPDATE " + table + " SET kills = 0, deaths = 0, streak = 0, best_streak = 0").thenApply(n -> null);
    }

    /** The best {@code limit} rows by a column or expression; only columns this class knows are allowed. */
    public CompletableFuture<List<Entry>> top(String expression, int limit, int minGames) {
        String order = switch (expression) {
            case "kills", "deaths" -> expression;
            case "streak" -> "best_streak";
            case "kdr" -> "(kills * 1.0 / CASE WHEN deaths = 0 THEN 1 ELSE deaths END)";
            default -> throw new IllegalArgumentException(expression);
        };
        String where = expression.equals("kdr") ? " WHERE kills + deaths >= " + Math.max(0, minGames) : " WHERE " + order + " > 0";
        return db.selectAsync("SELECT uuid, name, " + order + " FROM " + table + where + " ORDER BY " + order + " DESC, name ASC LIMIT "
                + Math.max(1, Math.min(limit, 1000)), rs -> new Entry(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getDouble(3)));
    }
}
