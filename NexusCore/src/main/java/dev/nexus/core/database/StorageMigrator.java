package dev.nexus.core.database;

import dev.nexus.core.util.NexusLogger;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Copies a Nexus SQLite database into the MySQL/MariaDB database NexusCore is using now.
 * <p>
 * The way to move a server to MySQL: switch {@code database.type} to {@code mysql} and restart (every plugin creates its
 * tables there through its migrations), then run {@code /nexus storage import <file>} with no players online. A backup
 * of the MySQL tables is written first. Each table is copied in its own transaction: its rows in MySQL are replaced by
 * the SQLite rows, column by column name, so a column the SQLite copy doesn't have keeps its default.
 *
 * @since 2.0
 */
@dev.nexus.core.api.ApiStatus.Experimental
public final class StorageMigrator {

    /** Outcome of an import: rows copied per table, and tables skipped with the reason. */
    public record Result(Map<String, Integer> copied, Map<String, String> skipped, File backup) {
        public int totalRows() {
            return copied.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    private static final int BATCH = 500;

    private final DatabaseService db;
    private final BackupService backups;
    private final NexusLogger logger;

    public StorageMigrator(DatabaseService db, BackupService backups, NexusLogger logger) {
        this.db = db;
        this.backups = backups;
        this.logger = logger;
    }

    public CompletableFuture<Result> importSqlite(File sqliteFile) {
        if (db.type() != DatabaseType.MYSQL) {
            return CompletableFuture.failedFuture(new IllegalStateException(
                    "Storage is SQLite. Switch database.type to mysql and restart first."));
        }
        if (!sqliteFile.isFile()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("No such file: " + sqliteFile));
        }
        return backups.backupAsync("pre-import").thenCompose(backup -> db.queryAsync(target -> {
            java.util.Properties readOnly = new java.util.Properties();
            readOnly.setProperty("open_mode", "1"); // SQLITE_OPEN_READONLY: the source file is never changed
            try (Connection source = DriverManager.getConnection("jdbc:sqlite:" + sqliteFile.getAbsolutePath(), readOnly)) {
                return copy(source, target, backup);
            }
        }));
    }

    private Result copy(Connection source, Connection target, File backup) throws SQLException {
        Map<String, Integer> copied = new LinkedHashMap<>();
        Map<String, String> skipped = new LinkedHashMap<>();
        Map<String, Integer> sourceVersions = versions(source);
        Map<String, Integer> targetVersions = versions(target);
        for (Map.Entry<String, Integer> e : sourceVersions.entrySet()) {
            Integer now = targetVersions.get(e.getKey());
            if (now != null && e.getValue() > now) {
                throw new SQLException("The SQLite file has newer " + e.getKey() + " data (v" + e.getValue()
                        + ") than this server (v" + now + "). Update the plugins first.");
            }
        }
        String versionsTable = db.table("schema_versions");
        Set<String> targetTables = new LinkedHashSet<>(backups.nexusTables(target));
        List<String> sourceTables = sqliteTables(source);
        for (String table : sourceTables) {
            if (table.equalsIgnoreCase(versionsTable)) {
                continue;
            }
            if (!targetTables.contains(table)) {
                skipped.put(table, "no such table in MySQL (is the plugin that owns it installed?)");
                continue;
            }
            List<String> columns = commonColumns(source, target, table);
            if (columns.isEmpty()) {
                skipped.put(table, "no columns in common");
                continue;
            }
            copied.put(table, copyTable(source, target, table, columns));
        }
        logger.info("Imported " + copied.values().stream().mapToInt(Integer::intValue).sum() + " rows from SQLite into "
                + copied.size() + " tables" + (skipped.isEmpty() ? "." : "; skipped: " + skipped));
        return new Result(copied, skipped, backup);
    }

    private int copyTable(Connection source, Connection target, String table, List<String> columns) throws SQLException {
        String list = String.join(", ", columns.stream().map(c -> "`" + c + "`").toList());
        String marks = String.join(", ", columns.stream().map(c -> "?").toList());
        boolean auto = target.getAutoCommit();
        target.setAutoCommit(false);
        int rows = 0;
        try {
            try (Statement st = target.createStatement()) {
                st.executeUpdate("DELETE FROM `" + table + "`");
            }
            try (Statement read = source.createStatement();
                 ResultSet rs = read.executeQuery("SELECT " + String.join(", ", columns.stream().map(c -> "\"" + c + "\"").toList())
                         + " FROM \"" + table + "\"");
                 PreparedStatement write = target.prepareStatement("INSERT INTO `" + table + "` (" + list + ") VALUES (" + marks + ")")) {
                int inBatch = 0;
                while (rs.next()) {
                    for (int i = 1; i <= columns.size(); i++) {
                        write.setObject(i, rs.getObject(i));
                    }
                    write.addBatch();
                    rows++;
                    if (++inBatch == BATCH) {
                        write.executeBatch();
                        inBatch = 0;
                    }
                }
                if (inBatch > 0) {
                    write.executeBatch();
                }
            }
            target.commit();
            return rows;
        } catch (SQLException | RuntimeException e) {
            target.rollback();
            throw new SQLException("Importing " + table + " failed (nothing in it was changed): " + e.getMessage(), e);
        } finally {
            target.setAutoCommit(auto);
        }
    }

    private static List<String> sqliteTables(Connection c) throws SQLException {
        List<String> out = new ArrayList<>();
        try (Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name")) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    private static List<String> commonColumns(Connection source, Connection target, String table) throws SQLException {
        Set<String> targetColumns = new HashSet<>();
        for (String column : columns(target, "SELECT * FROM `" + table + "` WHERE 1 = 0")) {
            targetColumns.add(column.toLowerCase(Locale.ROOT));
        }
        List<String> out = new ArrayList<>();
        for (String column : columns(source, "SELECT * FROM \"" + table + "\" WHERE 1 = 0")) {
            if (targetColumns.contains(column.toLowerCase(Locale.ROOT)) && column.matches("[A-Za-z0-9_]+")) {
                out.add(column);
            }
        }
        return out;
    }

    private static Set<String> columns(Connection c, String sql) throws SQLException {
        Set<String> out = new LinkedHashSet<>();
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            ResultSetMetaData meta = rs.getMetaData();
            for (int i = 1; i <= meta.getColumnCount(); i++) {
                out.add(meta.getColumnName(i));
            }
        }
        return out;
    }

    private Map<String, Integer> versions(Connection c) throws SQLException {
        Map<String, Integer> out = new HashMap<>();
        String table = db.table("schema_versions");
        try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT namespace, version FROM " + table)) {
            while (rs.next()) {
                out.put(rs.getString(1), rs.getInt(2));
            }
        } catch (SQLException e) {
            // No versions table: an empty or non-Nexus database.
        }
        return out;
    }
}
