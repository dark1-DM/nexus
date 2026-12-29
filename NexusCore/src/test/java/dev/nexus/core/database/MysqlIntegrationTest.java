package dev.nexus.core.database;

import dev.nexus.core.util.NexusLogger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Runs against a real MySQL/MariaDB server when {@code NEXUS_TEST_MYSQL} is set to
 * {@code host:port/database:user:password} (an empty, throwaway database: every test drops its tables).
 */
class MysqlIntegrationTest {

    @TempDir
    File dir;
    DatabaseService mysql;
    BackupService backups;
    NexusLogger logger = new NexusLogger(Logger.getLogger("test"), false);

    static DatabaseSettings settings(String prefix) {
        String spec = System.getenv("NEXUS_TEST_MYSQL");
        assumeTrue(spec != null && !spec.isBlank(), "NEXUS_TEST_MYSQL not set");
        String[] p = spec.split(":");
        String host = p[0];
        String[] portDb = p[1].split("/");
        return new DatabaseSettings(DatabaseType.MYSQL, prefix, "", host, Integer.parseInt(portDb[0]), portDb[1], p[2],
                p.length > 3 ? p[3] : "", "useSSL=false&allowPublicKeyRetrieval=true", 8, 5000, 60000);
    }

    @BeforeEach
    void open() throws Exception {
        mysql = new DatabaseService(settings("it_"), dir, logger);
        dropAll(mysql);
        mysql = new DatabaseService(settings("it_"), dir, logger);
        backups = new BackupService(mysql, new File(dir, "backups"), logger);
        mysql.attachBackups(backups);
    }

    @AfterEach
    void close() throws Exception {
        if (mysql != null) {
            dropAll(mysql);
        }
    }

    private void dropAll(DatabaseService db) throws Exception {
        db.run(c -> {
            BackupService b = new BackupService(db, dir, logger);
            for (String t : b.nexusTables(c)) {
                try (Statement st = c.createStatement()) {
                    st.execute("DROP TABLE `" + t + "`");
                }
            }
        });
        db.close();
    }

    private List<Migration> schema(DatabaseService db) {
        return List.of(Migration.of(1, "create", db, d -> List.of(
                "CREATE TABLE " + d.table("stats") + " (uuid CHAR(36) NOT NULL PRIMARY KEY, value INT NOT NULL, note TEXT)")));
    }

    /** The relog race: with an 8-connection pool, every load queued after a save must see that save. */
    @Test
    void loadAfterSaveAlwaysSeesTheSaveOnAPool() throws Exception {
        mysql.migrate("it", schema(mysql));
        String upsert = mysql.type().upsert(mysql.table("stats"), List.of("uuid"), List.of("uuid", "value", "note"));
        List<CompletableFuture<Boolean>> checks = new ArrayList<>();
        for (int round = 1; round <= 300; round++) {
            UUID player = UUID.nameUUIDFromBytes(("p" + (round % 20)).getBytes(StandardCharsets.UTF_8));
            int value = round;
            mysql.forPlayer(player).updateAsync(upsert, player, value, "x".repeat(2000));
            checks.add(mysql.forPlayer(player).selectOneAsync("SELECT value FROM " + mysql.table("stats") + " WHERE uuid = ?",
                    rs -> rs.getInt(1), player).thenApply(v -> v.orElse(-1) == value));
        }
        for (CompletableFuture<Boolean> check : checks) {
            assertTrue(check.get(30, TimeUnit.SECONDS));
        }
    }

    @Test
    void mysqlDumpRestoresToTheSameRows() throws Exception {
        mysql.migrate("it", schema(mysql));
        mysql.update("INSERT INTO it_stats (uuid, value, note) VALUES (?, ?, ?)", UUID.randomUUID(), 7, "it's a \\ test\n");
        mysql.update("INSERT INTO it_stats (uuid, value, note) VALUES (?, ?, ?)", UUID.randomUUID(), 8, null);
        File dump = backups.backupAsync("manual").get(30, TimeUnit.SECONDS);
        assertTrue(dump.getName().endsWith(".sql.gz"));
        mysql.update("DELETE FROM it_stats");
        String sql;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                new GZIPInputStream(Files.newInputStream(dump.toPath())), StandardCharsets.UTF_8))) {
            sql = in.lines().reduce("", (a, b) -> a + b + "\n");
        }
        mysql.run(c -> {
            try (Statement st = c.createStatement()) {
                for (String statement : sql.split(";\n")) {
                    String s = statement.lines().filter(l -> !l.startsWith("--")).reduce("", (a, b) -> a + b + "\n").strip();
                    if (!s.isEmpty()) {
                        st.execute(s);
                    }
                }
            }
        });
        assertEquals(2, mysql.selectOne("SELECT COUNT(*) FROM it_stats", rs -> rs.getInt(1)).orElseThrow());
        assertEquals("it's a \\ test\n", mysql.selectOne("SELECT note FROM it_stats WHERE value = 7",
                rs -> rs.getString(1)).orElseThrow());
    }

    /** A move between two tables while the dump runs must not show up half in the file. */
    @Test
    void mysqlDumpIsOnePointInTime() throws Exception {
        mysql.run(c -> {
            try (Statement st = c.createStatement()) {
                for (String table : List.of("it_bank", "it_wallet")) {
                    st.execute("CREATE TABLE " + table + " (id INT PRIMARY KEY, amount INT NOT NULL)");
                }
                st.execute("INSERT INTO it_bank VALUES (1, 0)");
                st.execute("INSERT INTO it_wallet VALUES (1, 100)");
            }
        });
        boolean[] moved = {false};
        java.io.StringWriter sql = new java.io.StringWriter() {
            @Override
            public void write(String s) {
                super.write(s);
                // it_bank is being read; move the money before the dump reaches it_wallet
                if (!moved[0] && s.startsWith("INSERT INTO `it_bank`")) {
                    moved[0] = true;
                    try {
                        mysql.transaction(c -> {
                            try (Statement st = c.createStatement()) {
                                st.executeUpdate("UPDATE it_wallet SET amount = 0");
                                st.executeUpdate("UPDATE it_bank SET amount = 100");
                            }
                            return null;
                        });
                    } catch (java.sql.SQLException e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
        };
        mysql.run(c -> {
            try {
                backups.dumpMysql(c, sql);
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        assertTrue(moved[0]);
        assertTrue(sql.toString().contains("INSERT INTO `it_bank` VALUES\n(1, 0);"), sql.toString());
        assertTrue(sql.toString().contains("INSERT INTO `it_wallet` VALUES\n(1, 100);"), sql.toString());
    }

    @Test
    void importsASqliteDatabase() throws Exception {
        DatabaseSettings lite = new DatabaseSettings(DatabaseType.SQLITE, "it_", "old.db", "", 0, "", "", "", "", 1, 5000, 60000);
        DatabaseService sqlite = new DatabaseService(lite, dir, logger);
        sqlite.migrate("it", schema(sqlite));
        for (int i = 0; i < 1234; i++) {
            sqlite.update("INSERT INTO it_stats (uuid, value, note) VALUES (?, ?, ?)", UUID.randomUUID(), i, "n" + i);
        }
        sqlite.update("CREATE TABLE it_orphan (id INT)");
        sqlite.close();
        mysql.migrate("it", schema(mysql));
        mysql.update("INSERT INTO it_stats (uuid, value, note) VALUES (?, ?, ?)", UUID.randomUUID(), -1, "replaced");
        StorageMigrator.Result result = new StorageMigrator(mysql, backups, logger).importSqlite(new File(dir, "old.db"))
                .get(60, TimeUnit.SECONDS);
        assertEquals(1234, result.copied().get("it_stats"));
        assertTrue(result.skipped().containsKey("it_orphan"));
        assertEquals(1234, mysql.selectOne("SELECT COUNT(*) FROM it_stats", rs -> rs.getInt(1)).orElseThrow());
        assertEquals(0, mysql.selectOne("SELECT COUNT(*) FROM it_stats WHERE value = -1", rs -> rs.getInt(1)).orElseThrow());
        assertTrue(result.backup().isFile());
    }

    /** Delete-then-insert on an indexed column from many threads is the pattern that deadlocked first joins. */
    @Test
    void concurrentDeleteThenInsertTransactionsAllSucceed() throws Exception {
        mysql.run(c -> {
            try (Statement st = c.createStatement()) {
                st.execute("CREATE TABLE " + mysql.table("nodes") + " (id INT AUTO_INCREMENT PRIMARY KEY, holder CHAR(36) NOT NULL, k VARCHAR(64) NOT NULL)");
                st.execute("CREATE INDEX it_nodes_holder ON " + mysql.table("nodes") + " (holder)");
            }
        });
        int threads = 12;
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        List<java.util.concurrent.Future<Integer>> results = new java.util.ArrayList<>();
        for (int i = 0; i < threads; i++) {
            String holder = java.util.UUID.randomUUID().toString();
            results.add(pool.submit(() -> {
                start.await();
                return mysql.transaction(c -> {
                    try (var del = c.prepareStatement("DELETE FROM " + mysql.table("nodes") + " WHERE holder = ?")) {
                        del.setString(1, holder);
                        del.executeUpdate();
                    }
                    try (var ins = c.prepareStatement("INSERT INTO " + mysql.table("nodes") + " (holder, k) VALUES (?, ?)")) {
                        ins.setString(1, holder);
                        ins.setString(2, "group.default");
                        return ins.executeUpdate();
                    }
                });
            }));
        }
        start.countDown();
        for (var f : results) {
            assertEquals(1, f.get(30, java.util.concurrent.TimeUnit.SECONDS));
        }
        pool.shutdown();
    }
}
