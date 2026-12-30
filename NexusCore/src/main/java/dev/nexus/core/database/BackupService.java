package dev.nexus.core.database;

import dev.nexus.core.util.NexusLogger;

import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;
import java.util.zip.GZIPOutputStream;

/**
 * Backups of every Nexus table.
 * <p>
 * SQLite: a consistent copy of the database file made with {@code VACUUM INTO} while the server runs. MySQL/MariaDB:
 * a gzip-compressed SQL file with {@code CREATE TABLE} and {@code INSERT} statements for every table with the Nexus
 * prefix, which can be loaded back with the {@code mysql} client. The dump is read in one consistent-snapshot
 * transaction, so all InnoDB tables show the same moment even while the server keeps writing. Files go to
 * {@code plugins/NexusCore/backups/} and only the newest {@code keep} are kept.
 * <p>
 * A backup is taken automatically before the first schema migration that changes existing data, so an upgrade can
 * always be undone.
 *
 * @since 2.0
 */
@dev.nexus.core.api.ApiStatus.Experimental
public final class BackupService {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);
    private static final Pattern FILE = Pattern.compile("nexus-(sqlite|mysql)-\\d{8}-\\d{6}-[a-z0-9-]+\\.(db|sql\\.gz)");
    private static final Pattern STAMP_IN_NAME = Pattern.compile("\\d{8}-\\d{6}");
    private static final Pattern REASON = Pattern.compile("[^a-z0-9-]+");
    private static final int INSERT_BATCH = 200;

    private final DatabaseService db;
    private final File folder;
    private final NexusLogger logger;
    private volatile int keep = 10;
    private volatile boolean beforeMigrations = true;
    private volatile boolean migrationBackupDone;

    public BackupService(DatabaseService db, File folder, NexusLogger logger) {
        this.db = db;
        this.folder = folder;
        this.logger = logger;
    }

    public void configure(int keep, boolean beforeMigrations) {
        this.keep = Math.max(1, keep);
        this.beforeMigrations = beforeMigrations;
    }

    public File folder() {
        return folder;
    }

    /** Called by {@link DatabaseService#migrate} before it changes tables that already hold data. Once per start. */
    void beforeMigration(String namespace, int from, int to) throws SQLException {
        if (!beforeMigrations || migrationBackupDone) {
            return;
        }
        migrationBackupDone = true;
        logger.info("Backing up the database before migrating " + namespace + " from v" + from + " to v" + to + "...");
        File file = backupBlocking("pre-migration");
        logger.info("Backup written: " + file.getName());
    }

    /** Takes a backup on the database thread. */
    public CompletableFuture<File> backupAsync(String reason) {
        return db.queryAsync(connection -> {
            try {
                return write(connection, reason);
            } catch (IOException e) {
                throw new SQLException("Could not write backup: " + e.getMessage(), e);
            }
        });
    }

    /** Takes a backup on the calling thread (startup and shutdown only). */
    public File backupBlocking(String reason) throws SQLException {
        return db.query(connection -> {
            try {
                return write(connection, reason);
            } catch (IOException e) {
                throw new SQLException("Could not write backup: " + e.getMessage(), e);
            }
        });
    }

    /** Backup files, newest first. */
    public List<File> list() {
        File[] files = folder.listFiles((dir, name) -> FILE.matcher(name).matches());
        if (files == null) {
            return List.of();
        }
        List<File> out = new ArrayList<>(Arrays.asList(files));
        // By the time in the name, not the whole name: "nexus-sqlite-..." would otherwise sort above a newer
        // "nexus-mysql-..." after a switch to MySQL, and pruning would delete the newest backups.
        out.sort(Comparator.comparing((File f) -> stamp(f.getName())).thenComparing(File::getName).reversed());
        return out;
    }

    /** The "yyyyMMdd-HHmmss" part of a backup file name. */
    static String stamp(String name) {
        java.util.regex.Matcher m = STAMP_IN_NAME.matcher(name);
        return m.find() ? m.group() : "";
    }

    private File write(Connection connection, String reason) throws SQLException, IOException {
        if (!folder.exists() && !folder.mkdirs()) {
            throw new IOException("Could not create " + folder);
        }
        String tag = REASON.matcher(reason == null ? "manual" : reason.toLowerCase(Locale.ROOT)).replaceAll("-");
        String stamp = LocalDateTime.now().format(STAMP);
        File file;
        if (db.type() == DatabaseType.SQLITE) {
            file = unique(new File(folder, "nexus-sqlite-" + stamp + "-" + tag + ".db"));
            try (Statement st = connection.createStatement()) {
                st.execute("VACUUM INTO '" + file.getAbsolutePath().replace("'", "''") + "'");
            }
        } else {
            file = unique(new File(folder, "nexus-mysql-" + stamp + "-" + tag + ".sql.gz"));
            File partial = new File(folder, file.getName() + ".part");
            try (Writer out = new BufferedWriter(new OutputStreamWriter(
                    new GZIPOutputStream(Files.newOutputStream(partial.toPath())), StandardCharsets.UTF_8))) {
                dumpMysql(connection, out);
            } catch (SQLException | IOException | RuntimeException e) {
                Files.deleteIfExists(partial.toPath());
                throw e;
            }
            Files.move(partial.toPath(), file.toPath());
        }
        prune();
        return file;
    }

    private static File unique(File file) {
        if (!file.exists()) {
            return file;
        }
        String name = file.getName();
        int dot = name.indexOf('.');
        for (int i = 2; ; i++) {
            File next = new File(file.getParentFile(), name.substring(0, dot) + "-" + i + name.substring(dot));
            if (!next.exists()) {
                return next;
            }
        }
    }

    private void prune() {
        List<File> files = list();
        for (int i = keep; i < files.size(); i++) {
            File old = files.get(i);
            if (!old.delete()) {
                logger.warn("Could not delete old backup " + old.getName());
            }
        }
    }

    // ---- MySQL dump ----

    /** Writes every table as it was at one point in time: all reads happen in one REPEATABLE READ snapshot. */
    void dumpMysql(Connection c, Writer out) throws SQLException, IOException {
        boolean autoCommit = c.getAutoCommit();
        int isolation = c.getTransactionIsolation();
        c.setAutoCommit(false);
        try {
            c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            try (Statement st = c.createStatement()) {
                st.execute("START TRANSACTION WITH CONSISTENT SNAPSHOT");
            }
            dumpTables(c, out);
        } finally {
            c.rollback(); // nothing was written: this only ends the snapshot
            c.setTransactionIsolation(isolation);
            c.setAutoCommit(autoCommit);
        }
    }

    private void dumpTables(Connection c, Writer out) throws SQLException, IOException {
        out.write("-- Nexus backup " + LocalDateTime.now() + "\n");
        out.write("SET FOREIGN_KEY_CHECKS=0;\nSET NAMES utf8mb4;\n\n");
        for (String table : nexusTables(c)) {
            try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SHOW CREATE TABLE `" + table + "`")) {
                if (!rs.next()) {
                    continue;
                }
                out.write("DROP TABLE IF EXISTS `" + table + "`;\n");
                out.write(rs.getString(2));
                out.write(";\n\n");
            }
            try (Statement st = c.createStatement(ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
                st.setFetchSize(Integer.MIN_VALUE); // Connector/J: stream row by row instead of holding the table in memory
                try (ResultSet rs = st.executeQuery("SELECT * FROM `" + table + "`")) {
                    ResultSetMetaData meta = rs.getMetaData();
                    int columns = meta.getColumnCount();
                    int inBatch = 0;
                    while (rs.next()) {
                        out.write(inBatch == 0 ? "INSERT INTO `" + table + "` VALUES\n(" : ",\n(");
                        for (int i = 1; i <= columns; i++) {
                            if (i > 1) {
                                out.write(", ");
                            }
                            out.write(literal(rs.getObject(i)));
                        }
                        out.write(")");
                        if (++inBatch == INSERT_BATCH) {
                            out.write(";\n");
                            inBatch = 0;
                        }
                    }
                    if (inBatch > 0) {
                        out.write(";\n");
                    }
                    out.write("\n");
                }
            }
        }
        out.write("SET FOREIGN_KEY_CHECKS=1;\n");
    }

    /** Tables of this Nexus install: names starting with the table prefix. */
    List<String> nexusTables(Connection c) throws SQLException {
        String prefix = db.table("x");
        prefix = prefix.substring(0, prefix.length() - 1);
        List<String> out = new ArrayList<>();
        if (db.type() == DatabaseType.SQLITE) {
            try (Statement st = c.createStatement();
                 ResultSet rs = st.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name")) {
                while (rs.next()) {
                    String name = rs.getString(1);
                    if (name.startsWith(prefix) && !name.startsWith("sqlite_")) {
                        out.add(name);
                    }
                }
            }
            return out;
        }
        try (PreparedStatement ps = c.prepareStatement("SELECT table_name FROM information_schema.tables "
                + "WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE' ORDER BY table_name")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    String name = rs.getString(1);
                    if (name.startsWith(prefix)) {
                        out.add(name);
                    }
                }
            }
        }
        return out;
    }

    static String literal(Object value) {
        if (value == null) {
            return "NULL";
        }
        if (value instanceof Boolean b) {
            return b ? "1" : "0";
        }
        if (value instanceof Number n) {
            return n.toString();
        }
        if (value instanceof byte[] bytes) {
            return bytes.length == 0 ? "''" : "X'" + HexFormat.of().formatHex(bytes) + "'";
        }
        String s = value.toString();
        StringBuilder sb = new StringBuilder(s.length() + 2).append('\'');
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            switch (ch) {
                case '\'' -> sb.append("\\'");
                case '\\' -> sb.append("\\\\");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\0' -> sb.append("\\0");
                case '\u001a' -> sb.append("\\Z");
                default -> sb.append(ch);
            }
        }
        return sb.append('\'').toString();
    }
}
