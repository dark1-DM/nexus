package dev.nexus.pluginmanager.errors;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Error groups in the shared Nexus database (table {@code <prefix>pm_errors}). Rows are keyed by server and
 * fingerprint so servers sharing one database do not mix their counts.
 */
public final class ErrorRepository {

    private final DatabaseService db;
    private final String table;
    private final String server;

    public ErrorRepository(DatabaseService db, String server) throws SQLException {
        this.db = db;
        this.table = db.table("pm_errors");
        this.server = server;
        db.migrate("pluginmanager", List.of(Migration.of(1, "create error table", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "server VARCHAR(64) NOT NULL, "
                        + "plugin VARCHAR(64) NOT NULL, "
                        + "fingerprint VARCHAR(32) NOT NULL, "
                        + "method VARCHAR(16) NOT NULL, "
                        + "level VARCHAR(8) NOT NULL, "
                        + "exception VARCHAR(255) NOT NULL, "
                        + "message VARCHAR(400) NOT NULL, "
                        + "stack TEXT NOT NULL, "
                        + "count BIGINT NOT NULL, "
                        + "first_seen BIGINT NOT NULL, "
                        + "last_seen BIGINT NOT NULL, "
                        + "PRIMARY KEY (server, plugin, fingerprint))"))));
    }

    /** Writes the groups (insert or update). */
    public CompletableFuture<Void> save(List<ErrorGroup> groups) {
        if (groups.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        String sql = db.type().upsert(table, List.of("server", "plugin", "fingerprint"),
                List.of("server", "plugin", "fingerprint", "method", "level", "exception", "message", "stack",
                        "count", "first_seen", "last_seen"));
        return db.runAsync(connection -> {
            try (var ps = connection.prepareStatement(sql)) {
                for (ErrorGroup g : groups) {
                    DatabaseService.bind(ps, server, g.plugin(), g.fingerprint(), g.method().name(), g.level(),
                            clip(g.exception(), 255), clip(g.message(), 400), g.stack(), g.count(), g.firstSeen(), g.lastSeen());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        });
    }

    /** This server's stored groups. */
    public CompletableFuture<List<ErrorGroup>> load() {
        return db.selectAsync("SELECT plugin, fingerprint, method, level, exception, message, stack, count, first_seen, last_seen"
                        + " FROM " + table + " WHERE server = ?",
                rs -> new ErrorGroup(rs.getString(2).substring(0, Math.min(8, rs.getString(2).length())), rs.getString(2),
                        rs.getString(1), Attribution.Method.valueOf(rs.getString(3)), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getLong(8), rs.getLong(9), rs.getLong(10)), server);
    }

    /** Removes the stored groups of one plugin, or all of this server's when {@code plugin} is null. */
    public CompletableFuture<Integer> delete(String plugin) {
        if (plugin == null) {
            return db.updateAsync("DELETE FROM " + table + " WHERE server = ?", server);
        }
        return db.updateAsync("DELETE FROM " + table + " WHERE server = ? AND plugin = ?", server, plugin);
    }

    /** Removes this server's groups last seen before {@code cutoff} (epoch milliseconds). */
    public CompletableFuture<Integer> deleteOlderThan(long cutoff) {
        return db.updateAsync("DELETE FROM " + table + " WHERE server = ? AND last_seen < ?", server, cutoff);
    }

    private static String clip(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }
}
