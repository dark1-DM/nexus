package dev.nexus.core.database;

import dev.nexus.core.util.NexusLogger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.StringWriter;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BackupServiceTest {

    @TempDir
    File dir;
    DatabaseService db;
    BackupService backups;

    @BeforeEach
    void open() {
        DatabaseSettings settings = new DatabaseSettings(DatabaseType.SQLITE, "t_", "data/nexus.db", "", 0, "", "", "",
                "", 1, 5000, 60000);
        NexusLogger logger = new NexusLogger(Logger.getLogger("test"), false);
        db = new DatabaseService(settings, dir, logger);
        backups = new BackupService(db, new File(dir, "backups"), logger);
        db.attachBackups(backups);
    }

    @AfterEach
    void close() {
        db.close();
    }

    private List<Migration> v1() {
        return List.of(Migration.of(1, "create", db, d -> List.of(
                "CREATE TABLE " + d.table("items") + " (id INTEGER PRIMARY KEY, name TEXT)")));
    }

    private List<Migration> v2() {
        return List.of(v1().getFirst(), Migration.of(2, "add qty", db, d -> List.of(
                "ALTER TABLE " + d.table("items") + " ADD COLUMN qty INT DEFAULT 0")));
    }

    @Test
    void sqliteBackupIsAConsistentCopy() throws Exception {
        db.migrate("demo", v1());
        db.update("INSERT INTO t_items (id, name) VALUES (?, ?)", 1, "it's \"quoted\"");
        File file = backups.backupAsync("manual").get(10, TimeUnit.SECONDS);
        assertTrue(file.getName().matches("nexus-sqlite-\\d{8}-\\d{6}-manual\\.db"), file.getName());
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
             Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT name FROM t_items WHERE id = 1")) {
            assertTrue(rs.next());
            assertEquals("it's \"quoted\"", rs.getString(1));
        }
    }

    @Test
    void backsUpOnceBeforeMigratingExistingData() throws Exception {
        db.migrate("demo", v1()); // new install: nothing to back up
        assertEquals(0, backups.list().size());
        db.update("INSERT INTO t_items (id, name) VALUES (?, ?)", 1, "kept");
        db.migrate("demo", v2()); // existing data changes: backup first
        assertEquals(1, backups.list().size());
        assertTrue(backups.list().getFirst().getName().contains("pre-migration"));
        // The backup holds the table as it was before the migration (no qty column yet).
        File file = backups.list().getFirst();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
             Statement st = c.createStatement(); ResultSet rs = st.executeQuery("SELECT * FROM t_items")) {
            assertEquals(2, rs.getMetaData().getColumnCount());
            assertTrue(rs.next());
        }
        db.migrate("demo", v2()); // nothing pending: no new backup
        assertEquals(1, backups.list().size());
    }

    @Test
    void keepsOnlyTheNewestFiles() throws Exception {
        backups.configure(3, true);
        db.migrate("demo", v1());
        for (int i = 0; i < 5; i++) {
            backups.backupBlocking("manual");
        }
        assertEquals(3, backups.list().size());
    }

    @Test
    void newestFirstAcrossStorageTypes() throws Exception {
        // After a switch from SQLite to MySQL, both kinds sit in the folder; the newest must come first either way,
        // or pruning would delete the newest MySQL backups.
        File folder = backups.folder();
        folder.mkdirs();
        for (String name : List.of("nexus-sqlite-20261201-100000-manual.db", "nexus-mysql-20261203-090000-manual.sql.gz",
                "nexus-sqlite-20261202-100000-manual.db", "nexus-mysql-20261204-120000-pre-import.sql.gz")) {
            assertTrue(new File(folder, name).createNewFile());
        }
        assertEquals(List.of("nexus-mysql-20261204-120000-pre-import.sql.gz", "nexus-mysql-20261203-090000-manual.sql.gz",
                        "nexus-sqlite-20261202-100000-manual.db", "nexus-sqlite-20261201-100000-manual.db"),
                backups.list().stream().map(File::getName).toList());
    }

    /**
     * Runs without a MySQL server: checks how the dump drives the connection. {@code MysqlIntegrationTest} checks the
     * result against a real one.
     */
    @Test
    void mysqlDumpReadsEveryTableInOneStreamingSnapshot() throws Exception {
        List<String> calls = new ArrayList<>();
        backups.dumpMysql(recordingConnection(calls), new StringWriter());
        assertEquals(List.of("autoCommit false", "isolation " + Connection.TRANSACTION_REPEATABLE_READ,
                        "START TRANSACTION WITH CONSISTENT SNAPSHOT",
                        "SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name",
                        "SHOW CREATE TABLE `t_a`", "fetchSize " + Integer.MIN_VALUE, "SELECT * FROM `t_a`",
                        "SHOW CREATE TABLE `t_b`", "fetchSize " + Integer.MIN_VALUE, "SELECT * FROM `t_b`",
                        "rollback", "isolation " + Connection.TRANSACTION_READ_COMMITTED, "autoCommit true"),
                calls);
    }

    /** A connection that records what is asked of it; the table list is t_a and t_b, every table is empty. */
    private static Connection recordingConnection(List<String> calls) {
        return fake(Connection.class, (method, args) -> switch (method) {
            case "getAutoCommit" -> true;
            case "getTransactionIsolation" -> Connection.TRANSACTION_READ_COMMITTED;
            case "setAutoCommit" -> record(calls, "autoCommit " + args[0]);
            case "setTransactionIsolation" -> record(calls, "isolation " + args[0]);
            case "rollback", "commit" -> record(calls, method);
            case "createStatement" -> fake(Statement.class, (m, a) -> switch (m) {
                case "setFetchSize" -> record(calls, "fetchSize " + a[0]);
                case "execute" -> {
                    record(calls, (String) a[0]);
                    yield false;
                }
                case "executeQuery" -> {
                    String sql = (String) a[0];
                    record(calls, sql);
                    yield rows(sql.startsWith("SELECT name") ? List.of("t_a", "t_b")
                            : sql.startsWith("SHOW") ? List.of("CREATE TABLE x (id INT)") : List.of());
                }
                default -> null;
            });
            default -> null;
        });
    }

    private static Object record(List<String> calls, String call) {
        calls.add(call);
        return null;
    }

    private static ResultSet rows(List<String> values) {
        int[] at = {-1};
        return fake(ResultSet.class, (m, a) -> switch (m) {
            case "next" -> ++at[0] < values.size();
            case "getString" -> values.get(at[0]);
            case "getMetaData" -> fake(java.sql.ResultSetMetaData.class, (mm, aa) -> 1);
            default -> null;
        });
    }

    private static <T> T fake(Class<T> type, BiFunction<String, Object[], Object> answer) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (proxy, method, args) -> answer.apply(method.getName(), args)));
    }

    @Test
    void sqlLiteralsAreEscaped() {
        assertEquals("NULL", BackupService.literal(null));
        assertEquals("42", BackupService.literal(42L));
        assertEquals("1", BackupService.literal(true));
        assertEquals("'a\\'b\\\\c\\nd'", BackupService.literal("a'b\\c\nd"));
        assertEquals("X'00ff'", BackupService.literal(new byte[]{0, (byte) 0xff}));
    }
}
