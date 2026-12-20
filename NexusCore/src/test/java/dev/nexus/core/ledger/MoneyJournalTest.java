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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/** The journal against a fake ledger that can "crash" between the steps. */
class MoneyJournalTest {

    /** Balances in memory plus a "stored" copy; a crash throws away what was not synced. */
    static final class FakeLedger implements LedgerService {
        final Map<UUID, Double> live = new HashMap<>();
        Map<UUID, Double> stored = new HashMap<>();
        final Set<String> liveKeys = new HashSet<>();
        Set<String> storedKeys = new HashSet<>();
        boolean canAnswer = true;
        boolean failSync;
        volatile Runnable beforeSync;
        volatile Runnable beforeApply;

        @Override
        public synchronized Result apply(String key, String reason, List<Leg> legs) {
            if (beforeApply != null) {
                beforeApply.run();
            }
            for (Leg l : legs) {
                if (l.amount() < 0 && live.getOrDefault(l.account(), 0.0) < -l.amount()) {
                    return Result.failure("Insufficient funds");
                }
            }
            for (Leg l : legs) {
                live.merge(l.account(), l.amount(), Double::sum);
            }
            liveKeys.add(key);
            return Result.success();
        }

        @Override
        public synchronized void sync() {
            if (beforeSync != null) {
                beforeSync.run();
            }
            if (failSync) {
                throw new IllegalStateException("disk gone");
            }
            stored = new HashMap<>(live);
            storedKeys = new HashSet<>(liveKeys);
        }

        @Override
        public synchronized Boolean applied(String key) {
            return canAnswer ? storedKeys.contains(key) : null;
        }

        @Override
        public boolean atomic() {
            return true;
        }

        @Override
        public String name() {
            return "fake";
        }

        synchronized void crash() {
            live.clear();
            live.putAll(stored);
            liveKeys.clear();
            liveKeys.addAll(storedKeys);
        }
    }

    @TempDir
    File dir;
    DatabaseService db;
    FakeLedger ledger;
    MoneyJournal journal;
    final List<String> committed = new ArrayList<>();
    final List<String> rolledBack = new ArrayList<>();
    final AtomicInteger commitFailures = new AtomicInteger();
    final UUID alice = UUID.randomUUID();
    final UUID vault = UUID.randomUUID();

    @BeforeEach
    void open() throws Exception {
        db = new DatabaseService(new DatabaseSettings(DatabaseType.SQLITE, "t_", "j.db", "", 0, "", "", "", "", 1, 5000, 60000), dir,
                new NexusLogger(Logger.getLogger("test"), true));
        ledger = new FakeLedger();
        ledger.live.put(alice, 100.0);
        ledger.stored.put(alice, 100.0);
        journal = new MoneyJournal(db, ledger, Logger.getLogger("test"));
        journal.register("bank", "deposit", new MoneyJournal.Handler() {
            @Override
            public void commit(java.sql.Connection c, MoneyJournal.Entry e) throws java.sql.SQLException {
                if (commitFailures.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                    throw new java.sql.SQLException("injected");
                }
                committed.add(e.data());
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                rolledBack.add(e.data());
            }
        });
    }

    @AfterEach
    void close() {
        journal.shutdown();
        db.close();
    }

    private List<LedgerService.Leg> deposit(double amount) {
        return List.of(new LedgerService.Leg(alice, -amount), new LedgerService.Leg(vault, amount));
    }

    @Test
    void successMovesMoneyAndCommitsOnce() {
        var out = journal.runNow("bank", "deposit", "alice:40", "test", deposit(40));
        assertTrue(out.ok());
        assertEquals(60.0, ledger.live.get(alice), 1e-9);
        assertEquals(40.0, ledger.live.get(vault), 1e-9);
        assertEquals(List.of("alice:40"), committed);
        assertEquals(60.0, ledger.stored.get(alice), 1e-9, "made durable before the commit");
    }

    @Test
    void recoveryNeverTouchesAMoveThatIsStillRunning() {
        int[] settledDuring = {-1};
        ledger.beforeSync = () -> settledDuring[0] = journal.recover("bank");
        var out = journal.runNow("bank", "deposit", "alice:20", "test", deposit(20));
        assertTrue(out.ok(), "the move finished normally");
        assertEquals(0, settledDuring[0], "recover() skipped the in-flight intent");
        assertEquals(List.of("alice:20"), committed);
        assertTrue(rolledBack.isEmpty());
    }

    @Test
    void failedMoveCommitsNothingAndRollsBack() {
        var out = journal.runNow("bank", "deposit", "alice:500", "test", deposit(500));
        assertFalse(out.ok());
        assertEquals("Insufficient funds", out.error());
        assertEquals(100.0, ledger.live.get(alice), 1e-9);
        assertTrue(committed.isEmpty());
        assertEquals(List.of("alice:500"), rolledBack);
        assertEquals(0, journal.recover("bank"), "nothing left open");
    }

    @Test
    void crashAfterTheMoveWasStoredCompletesTheCommit() throws Exception {
        commitFailures.set(2); // the commit fails twice (attempts), as if the process died right there
        var out = journal.runNow("bank", "deposit", "alice:30", "test", deposit(30));
        assertFalse(out.ok());
        assertTrue(committed.isEmpty());
        assertEquals(1, journal.open("bank").size());
        ledger.crash(); // the stored move survives
        assertEquals(70.0, ledger.live.get(alice), 1e-9);
        assertEquals(1, journal.recover("bank"));
        assertEquals(List.of("alice:30"), committed, "the plugin row follows the money");
        assertTrue(journal.open("bank").isEmpty());
        assertEquals(0, journal.recover("bank"), "settled once only");
    }

    @Test
    void crashBeforeTheMoveWasStoredCancelsTheIntent() throws Exception {
        ledger.failSync = true;
        var out = journal.runNow("bank", "deposit", "alice:30", "test", deposit(30));
        assertFalse(out.ok());
        ledger.crash(); // the unsynced move is lost
        assertEquals(100.0, ledger.live.get(alice), 1e-9);
        ledger.failSync = false;
        assertEquals(1, journal.recover("bank"));
        assertTrue(committed.isEmpty(), "no plugin row without the money");
        assertEquals(List.of("alice:30"), rolledBack);
        assertTrue(journal.open("bank").isEmpty());
    }

    @Test
    void aLedgerThatCannotAnswerLeavesTheIntentOpen() throws Exception {
        commitFailures.set(2);
        journal.runNow("bank", "deposit", "alice:10", "test", deposit(10));
        ledger.canAnswer = false;
        assertEquals(0, journal.recover("bank"));
        assertEquals(1, journal.open("bank").size());
        ledger.canAnswer = true;
        assertEquals(1, journal.recover("bank"));
    }

    @Test
    void concurrentMovesNeverLoseOrInventMoney() throws Exception {
        ledger.live.put(alice, 2000.0);
        ledger.stored.put(alice, 2000.0);
        List<Thread> ts = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            Thread t = new Thread(() -> {
                for (int n = 0; n < 25; n++) {
                    journal.runNow("bank", "deposit", "alice:10", "test", deposit(10));
                }
            });
            ts.add(t);
            t.start();
        }
        for (Thread t : ts) {
            t.join();
        }
        assertEquals(200, committed.size());
        assertEquals(2000.0, ledger.live.get(alice) + ledger.live.get(vault), 1e-9, "total money unchanged");
        assertEquals(0.0, ledger.live.get(alice), 1e-9);
        assertTrue(journal.open("bank").isEmpty());
    }

    @Test
    void prepareRefusalMovesNothingAndPrepareIsPartOfTheIntent() {
        var refused = journal.runNow("bank", "deposit", "alice:5", "t", deposit(5), c -> false);
        assertFalse(refused.ok());
        assertEquals(100.0, ledger.live.get(alice), 1e-9);
        assertTrue(rolledBack.isEmpty() && committed.isEmpty());
        var ok = journal.runNow("bank", "deposit", "alice:5", "t", deposit(5), c -> true);
        assertTrue(ok.ok());
    }

    @Test
    void unknownKindIsRefused() {
        assertFalse(journal.runNow("bank", "nope", "x", "t", deposit(1)).ok());
        assertEquals(100.0, ledger.live.get(alice), 1e-9);
    }

    // ---- two servers sharing one database ----

    /** A second "server": its own connection pool on the same database file, its own journal and in-flight set. */
    private DatabaseService db2;
    private MoneyJournal peer;
    private final java.util.concurrent.atomic.AtomicLong now = new java.util.concurrent.atomic.AtomicLong(1_000_000L);
    private final List<String> peerCommitted = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<String> peerRolledBack = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<String> committedSafe = new java.util.concurrent.CopyOnWriteArrayList<>();
    private final List<String> rolledBackSafe = new java.util.concurrent.CopyOnWriteArrayList<>();

    private MoneyJournal.Handler countingHandler(List<String> done, List<String> undone) {
        return new MoneyJournal.Handler() {
            @Override
            public void commit(java.sql.Connection c, MoneyJournal.Entry e) {
                done.add(e.data());
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                undone.add(e.data());
            }
        };
    }

    /** Two journals (server A and B) over the same ledger and the same journal table, sharing a controllable clock. */
    private MoneyJournal[] twoServers() throws Exception {
        journal.shutdown();
        db.close();
        db = new DatabaseService(new DatabaseSettings(DatabaseType.SQLITE, "t_", "j.db", "", 0, "", "", "", "", 1, 5000, 60000), dir,
                new NexusLogger(Logger.getLogger("test"), true));
        db2 = new DatabaseService(new DatabaseSettings(DatabaseType.SQLITE, "t_", "j.db", "", 0, "", "", "", "", 1, 5000, 60000), dir,
                new NexusLogger(Logger.getLogger("test"), true));
        MoneyJournal a = new MoneyJournal(db, ledger, Logger.getLogger("test"), "serverA", 30_000L, now::get);
        peer = new MoneyJournal(db2, ledger, Logger.getLogger("test"), "serverB", 30_000L, now::get);
        a.register("bank", "deposit", countingHandler(committedSafe, rolledBackSafe));
        peer.register("bank", "deposit", countingHandler(peerCommitted, peerRolledBack));
        journal = a;
        return new MoneyJournal[]{a, peer};
    }

    @org.junit.jupiter.api.AfterEach
    void closePeer() {
        if (peer != null) {
            peer.shutdown();
        }
        if (db2 != null) {
            db2.close();
        }
    }

    /** Leaves an intent behind as if server A died after the money was stored but before its commit. */
    private void strandIntentAfterStoredMove(MoneyJournal a) {
        a.register("bank", "deposit", new MoneyJournal.Handler() {
            @Override
            public void commit(java.sql.Connection c, MoneyJournal.Entry e) throws java.sql.SQLException {
                throw new java.sql.SQLException("server died");
            }
        });
        ledger.live.put(alice, 100.0);
        ledger.stored.put(alice, 100.0);
        ledger.live.remove(vault);
        ledger.stored.remove(vault);
        a.runNow("bank", "deposit", "alice:30", "test", deposit(30));
        a.register("bank", "deposit", countingHandler(committedSafe, rolledBackSafe)); // A is "back up" with a working handler
    }

    @Test
    void aLiveLeaseKeepsAnotherServerFromSettlingTheMove() throws Exception {
        MoneyJournal[] s = twoServers();
        int[] settledByPeer = {-1};
        ledger.beforeSync = () -> settledByPeer[0] = s[1].recover("bank");
        var out = s[0].runNow("bank", "deposit", "alice:20", "test", deposit(20));
        assertTrue(out.ok());
        assertEquals(0, settledByPeer[0], "B must not touch a move A is still working on");
        assertEquals(List.of("alice:20"), committedSafe);
        assertTrue(peerCommitted.isEmpty() && peerRolledBack.isEmpty());
    }

    @Test
    void anExpiredLeaseLetsTheOtherServerCompleteACrashedMove() throws Exception {
        MoneyJournal[] s = twoServers();
        strandIntentAfterStoredMove(s[0]);
        assertEquals(1, s[1].open("bank").size());
        assertEquals(0, s[1].recover("bank"), "A's lease is still valid, B waits");
        now.addAndGet(31_000L);
        assertEquals(1, s[1].recover("bank"));
        assertEquals(List.of("alice:30"), peerCommitted);
        assertTrue(s[0].open("bank").isEmpty());
    }

    @Test
    void twoServersRecoveringTheSameMoveCommitItExactlyOnce() throws Exception {
        for (int round = 0; round < 15; round++) {
            committedSafe.clear();
            peerCommitted.clear();
            MoneyJournal[] s = twoServers();
            strandIntentAfterStoredMove(s[0]);
            now.addAndGet(31_000L);
            java.util.concurrent.CyclicBarrier go = new java.util.concurrent.CyclicBarrier(2);
            Thread[] ts = new Thread[2];
            for (int i = 0; i < 2; i++) {
                MoneyJournal j = s[i];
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
            assertEquals(1, committedSafe.size() + peerCommitted.size(), "round " + round + ": one commit in total");
            assertTrue(s[0].open("bank").isEmpty());
            peer.shutdown();
            db2.close();
            peer = null;
            db2 = null;
        }
    }

    @Test
    void twoServersCancellingTheSameUnstoredMoveRollBackExactlyOnce() throws Exception {
        for (int round = 0; round < 15; round++) {
            rolledBackSafe.clear();
            peerRolledBack.clear();
            MoneyJournal[] s = twoServers();
            ledger.failSync = true;
            s[0].runNow("bank", "deposit", "alice:30", "test", deposit(30));
            ledger.crash();
            ledger.failSync = false;
            now.addAndGet(31_000L);
            java.util.concurrent.CyclicBarrier go = new java.util.concurrent.CyclicBarrier(2);
            Thread[] ts = new Thread[2];
            for (int i = 0; i < 2; i++) {
                MoneyJournal j = s[i];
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
            assertEquals(1, rolledBackSafe.size() + peerRolledBack.size(), "round " + round + ": one rollback in total");
            assertEquals(100.0, ledger.live.get(alice), 1e-9);
            peer.shutdown();
            db2.close();
            peer = null;
            db2 = null;
        }
    }

    @Test
    void aServerThatStalledPastItsLeaseUndoesItsMoveWhenRecoveryCancelledTheIntent() throws Exception {
        MoneyJournal[] s = twoServers();
        // A stalls right before the ledger call; its lease runs out and B cancels the intent (nothing stored yet)
        ledger.beforeApply = () -> {
            ledger.beforeApply = null;
            now.addAndGet(31_000L);
            s[1].recover("bank");
        };
        var out = s[0].runNow("bank", "deposit", "alice:10", "test", deposit(10));
        assertFalse(out.ok());
        assertTrue(committedSafe.isEmpty() && peerCommitted.isEmpty(), "no plugin row for a cancelled intent");
        assertEquals(1, rolledBackSafe.size() + peerRolledBack.size(), "rolled back once");
        assertEquals(100.0, ledger.live.get(alice), 1e-9, "the late move was reversed");
        assertEquals(0.0, ledger.live.getOrDefault(vault, 0.0), 1e-9);
    }

    @Test
    void shutdownWaitsForAMoveThatIsAlreadyRunning() throws Exception {
        ledger.beforeSync = () -> {
            try {
                Thread.sleep(300);
            } catch (InterruptedException ignored) {
            }
        };
        var f = journal.run("bank", "deposit", "alice:5", "test", deposit(5));
        Thread.sleep(50);
        journal.shutdown();
        assertTrue(f.isDone(), "shutdown returned only after the running move finished");
        assertEquals(List.of("alice:5"), committed);
    }
}
