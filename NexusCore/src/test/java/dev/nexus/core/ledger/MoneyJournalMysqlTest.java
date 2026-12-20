package dev.nexus.core.ledger;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.DatabaseSettings;
import dev.nexus.core.database.DatabaseType;
import dev.nexus.core.util.NexusLogger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Two servers recovering the same open intent on a real MySQL/MariaDB database (two connection pools, two journals), when
 * {@code NEXUS_TEST_MYSQL} is set to {@code host:port/database:user:password}. Every test drops its tables (prefix {@code mj_}).
 */
class MoneyJournalMysqlTest {

    @TempDir
    File dir;
    DatabaseService a;
    DatabaseService b;
    MoneyJournal one;
    MoneyJournal two;
    final AtomicLong now = new AtomicLong(System.currentTimeMillis());
    final List<String> committed = new CopyOnWriteArrayList<>();
    final List<String> rolledBack = new CopyOnWriteArrayList<>();
    final UUID alice = UUID.randomUUID();
    final UUID vault = UUID.randomUUID();
    MoneyJournalTest.FakeLedger ledger;
    NexusLogger logger = new NexusLogger(Logger.getLogger("test"), false);

    static DatabaseSettings settings() {
        String spec = System.getenv("NEXUS_TEST_MYSQL");
        assumeTrue(spec != null && !spec.isBlank(), "NEXUS_TEST_MYSQL not set");
        String[] p = spec.split(":");
        String[] portDb = p[1].split("/");
        return new DatabaseSettings(DatabaseType.MYSQL, "mj_", "", p[0], Integer.parseInt(portDb[0]), portDb[1], p[2],
                p.length > 3 ? p[3] : "", "useSSL=false&allowPublicKeyRetrieval=true", 4, 5000, 60000);
    }

    private final MoneyJournal.Handler handler = new MoneyJournal.Handler() {
        @Override
        public void commit(java.sql.Connection c, MoneyJournal.Entry e) {
            committed.add(e.data());
        }

        @Override
        public void rollback(MoneyJournal.Entry e) {
            rolledBack.add(e.data());
        }
    };

    @BeforeEach
    void open() throws Exception {
        a = new DatabaseService(settings(), new File(dir, "a"), logger);
        drop(a);
        a = new DatabaseService(settings(), new File(dir, "a"), logger);
        b = new DatabaseService(settings(), new File(dir, "b"), logger);
        ledger = new MoneyJournalTest.FakeLedger();
        ledger.live.put(alice, 1000.0);
        ledger.stored.put(alice, 1000.0);
        one = new MoneyJournal(a, ledger, Logger.getLogger("test"), "serverA", 30_000L, now::get);
        two = new MoneyJournal(b, ledger, Logger.getLogger("test"), "serverB", 30_000L, now::get);
        one.register("bank", "deposit", handler);
        two.register("bank", "deposit", handler);
    }

    @AfterEach
    void close() throws Exception {
        if (one != null) {
            one.shutdown();
        }
        if (two != null) {
            two.shutdown();
        }
        if (a != null) {
            drop(a);
        }
    }

    private void drop(DatabaseService db) throws Exception {
        db.run(c -> {
            List<String> tables = new ArrayList<>();
            try (var rs = c.getMetaData().getTables(c.getCatalog(), null, "mj\\_%", new String[]{"TABLE"})) {
                while (rs.next()) {
                    tables.add(rs.getString("TABLE_NAME"));
                }
            }
            for (String t : tables) {
                try (Statement st = c.createStatement()) {
                    st.execute("DROP TABLE `" + t + "`");
                }
            }
        });
        db.close();
        if (b != null && db != b) {
            b.close();
        }
    }

    private List<LedgerService.Leg> deposit(double amount) {
        return List.of(new LedgerService.Leg(alice, -amount), new LedgerService.Leg(vault, amount));
    }

    /** Server A stores the move and dies before its commit. */
    private void strand() {
        ledger.failSync = false;
        one.register("bank", "deposit", new MoneyJournal.Handler() {
            @Override
            public void commit(java.sql.Connection c, MoneyJournal.Entry e) throws java.sql.SQLException {
                throw new java.sql.SQLException("server died");
            }
        });
        one.runNow("bank", "deposit", "alice:30", "test", deposit(30));
        one.register("bank", "deposit", handler);
    }

    @Test
    void aSecondMigrationRunFindsTheLeaseColumns() throws Exception {
        assertTrue(one.open("bank").isEmpty());
        assertTrue(two.open("bank").isEmpty());
    }

    @Test
    void twoServersRecoveringTheSameMoveCommitItExactlyOnce() throws Exception {
        for (int round = 0; round < 10; round++) {
            committed.clear();
            strand();
            now.addAndGet(31_000L);
            CyclicBarrier go = new CyclicBarrier(2);
            Thread[] ts = new Thread[2];
            MoneyJournal[] js = {one, two};
            for (int i = 0; i < 2; i++) {
                MoneyJournal j = js[i];
                ts[i] = new Thread(() -> {
                    try {
                        go.await();
                    } catch (Exception ignored) {
                    }
                    j.recover("bank");
                });
                ts[i].start();
            }
            for (Thread t : ts) {
                t.join();
            }
            assertEquals(1, committed.size(), "round " + round + ": committed once");
            assertTrue(one.open("bank").isEmpty());
        }
    }

    @Test
    void aLiveLeaseOfOneServerIsRespectedByTheOther() throws Exception {
        int[] settledByTwo = {-1};
        ledger.beforeSync = () -> settledByTwo[0] = two.recover("bank");
        assertTrue(one.runNow("bank", "deposit", "alice:20", "test", deposit(20)).ok());
        assertEquals(0, settledByTwo[0]);
        assertEquals(List.of("alice:20"), committed);
    }
}
