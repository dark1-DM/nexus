package dev.nexus.core;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.DatabaseSettings;
import dev.nexus.core.database.DatabaseType;
import dev.nexus.core.database.Migration;
import dev.nexus.core.util.NexusLogger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DatabaseServiceTest {

    @TempDir
    File dir;
    DatabaseService db;

    @BeforeEach
    void open() {
        DatabaseSettings settings = new DatabaseSettings(DatabaseType.SQLITE, "t_", "sub/test.db", "", 0, "", "", "",
                "", 1, 5000, 60000);
        db = new DatabaseService(settings, dir, new NexusLogger(Logger.getLogger("test"), true));
    }

    @AfterEach
    void close() {
        db.close();
    }

    @Test
    void createsFileAndAppliesMigrationsOnce() throws Exception {
        assertTrue(new File(dir, "sub/test.db").exists());
        List<Migration> migrations = List.of(
                Migration.of(1, "create", db, d -> List.of("CREATE TABLE " + d.table("items") + " (id "
                        + d.type().autoIncrementPrimaryKey() + ", name TEXT)")),
                Migration.of(2, "add column", db, d -> List.of("ALTER TABLE " + d.table("items") + " ADD COLUMN qty INT DEFAULT 0")));
        assertEquals(2, db.migrate("demo", migrations));
        // Running again is a no-op (would fail if CREATE TABLE ran twice).
        assertEquals(2, db.migrate("demo", migrations));
        assertEquals(2, db.schemaVersion("demo"));
        assertEquals(0, db.schemaVersion("other"));

        db.update("INSERT INTO t_items (name, qty) VALUES (?, ?)", "apple", 3);
        Optional<Integer> qty = db.selectOne("SELECT qty FROM t_items WHERE name = ?", rs -> rs.getInt(1), "apple");
        assertEquals(3, qty.orElseThrow());
    }

    @Test
    void failedMigrationRollsBackAndKeepsVersion() throws Exception {
        db.migrate("broken", List.of(Migration.of(1, "ok", db, d -> List.of("CREATE TABLE t_ok (id INT)"))));
        assertThrows(SQLException.class, () -> db.migrate("broken", List.of(
                Migration.of(1, "ok", db, d -> List.of("CREATE TABLE t_ok (id INT)")),
                Migration.of(2, "bad", db, d -> List.of("THIS IS NOT SQL")))));
        assertEquals(1, db.schemaVersion("broken"));
    }

    @Test
    void upsertAndAsyncHelpersWork() throws Exception {
        db.update("CREATE TABLE t_kv (k VARCHAR(10) PRIMARY KEY, v INT)");
        String upsert = db.type().upsert(db.table("kv"), List.of("k"), List.of("k", "v"));
        db.updateAsync(upsert, "a", 1).get(5, TimeUnit.SECONDS);
        db.updateAsync(upsert, "a", 2).get(5, TimeUnit.SECONDS);
        List<Integer> values = db.selectAsync("SELECT v FROM t_kv", rs -> rs.getInt(1)).get(5, TimeUnit.SECONDS);
        assertEquals(List.of(2), values);
    }

    @Test
    void rejectsUnsafeTableNames() {
        assertThrows(IllegalArgumentException.class, () -> db.table("x; DROP TABLE y"));
    }

    @Test
    void transactionRunsAgainWhenChosenAsDeadlockVictim() throws Exception {
        int[] calls = {0};
        String result = db.transaction(c -> {
            if (++calls[0] < 3) {
                throw new SQLException("Deadlock found when trying to get lock", "40001", 1213);
            }
            return "done";
        });
        assertEquals("done", result);
        assertEquals(3, calls[0]);
    }

    @Test
    void transactionGivesUpAfterFourDeadlocksAndNeverRetriesOtherErrors() {
        int[] calls = {0};
        assertThrows(SQLException.class, () -> db.transaction(c -> {
            calls[0]++;
            throw new SQLException("deadlock", "40001", 1213);
        }));
        assertEquals(4, calls[0]);
        int[] other = {0};
        assertThrows(SQLException.class, () -> db.transaction(c -> {
            other[0]++;
            throw new SQLException("syntax error", "42000", 1064);
        }));
        assertEquals(1, other[0]);
    }
}
