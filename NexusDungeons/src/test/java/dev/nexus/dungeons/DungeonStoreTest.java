package dev.nexus.dungeons;

import dev.nexus.core.NexusCore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class DungeonStoreTest {

    private ServerMock server;
    private DungeonStore store;
    private final UUID a = UUID.randomUUID();
    private final UUID b = UUID.randomUUID();

    @BeforeEach
    void setUp() throws SQLException {
        server = MockBukkit.mock();
        NexusCore core = MockBukkit.load(NexusCore.class);
        store = new DungeonStore(core.database());
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private DungeonStore.RunRow row(String id, String server, List<UUID> members) {
        return new DungeonStore.RunRow(id, "crypt", "normal", server, members.getFirst(), members, DungeonStore.PREPARING, "", 7L, 1000L, 0, 0, Map.of());
    }

    @Test
    void keysAreCountedAndNeverGoBelowZero() throws SQLException {
        assertEquals(0, store.keys(a, "crypt"));
        store.addKeys(a, "crypt", 3);
        store.addKeys(a, "crypt", 2);
        assertEquals(5, store.keys(a, "crypt"));
        assertTrue(store.takeKeys(a, "crypt", 5));
        assertFalse(store.takeKeys(a, "crypt", 1));
        assertEquals(0, store.keys(a, "crypt"));
    }

    @Test
    void beginRunTakesTheKeysOfEveryoneOrNothing() throws SQLException {
        store.addKeys(a, "crypt", 1);
        // b has no key: nobody pays
        Optional<UUID> lacking = store.beginRun(row("run-1", "s1", List.of(a, b)), 1);
        assertEquals(Optional.of(b), lacking);
        assertEquals(1, store.keys(a, "crypt"));
        assertTrue(store.run("run-1").isEmpty());
        store.addKeys(b, "crypt", 1);
        assertTrue(store.beginRun(row("run-1", "s1", List.of(a, b)), 1).isEmpty());
        assertEquals(0, store.keys(a, "crypt"));
        assertEquals(0, store.keys(b, "crypt"));
        assertEquals(DungeonStore.PREPARING, store.run("run-1").orElseThrow().state());
    }

    @Test
    void abortGivesTheKeysBackExactlyOnce() throws SQLException {
        store.addKeys(a, "crypt", 2);
        store.addKeys(b, "crypt", 2);
        assertTrue(store.beginRun(row("run-2", "s1", List.of(a, b)), 2).isEmpty());
        assertTrue(store.activate("run-2", "inst-1"));
        assertTrue(store.abort("run-2", 5000));
        assertFalse(store.abort("run-2", 6000));
        assertEquals(2, store.keys(a, "crypt"));
        assertEquals(2, store.keys(b, "crypt"));
        assertEquals(DungeonStore.ABORTED, store.run("run-2").orElseThrow().state());
    }

    @Test
    void concurrentAbortsRefundOnce() throws Exception {
        store.addKeys(a, "crypt", 1);
        assertTrue(store.beginRun(row("run-3", "s1", List.of(a)), 1).isEmpty());
        ExecutorService pool = Executors.newFixedThreadPool(6);
        AtomicInteger wins = new AtomicInteger();
        List<Future<?>> futures = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) {
            futures.add(pool.submit(() -> {
                try {
                    if (store.abort("run-3", 10)) {
                        wins.incrementAndGet();
                    }
                } catch (SQLException e) {
                    throw new IllegalStateException(e);
                }
            }));
        }
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();
        assertEquals(1, wins.get());
        assertEquals(1, store.keys(a, "crypt"));
    }

    @Test
    void aFailedRunKeepsItsKeysSpentAndCannotBeAborted() throws SQLException {
        store.addKeys(a, "crypt", 1);
        store.beginRun(row("run-4", "s1", List.of(a)), 1);
        store.activate("run-4", "i");
        assertTrue(store.fail("run-4", 100, 90));
        assertFalse(store.fail("run-4", 101, 91));
        assertFalse(store.abort("run-4", 102));
        assertEquals(0, store.keys(a, "crypt"));
    }

    @Test
    void completionIsRecordedOnceWithRecordsLockoutsAndClaims() throws SQLException {
        store.beginRun(row("run-5", "s1", List.of(a, b)), 0);
        store.activate("run-5", "i");
        Map<UUID, String> who = new LinkedHashMap<>();
        who.put(a, "Alice");
        who.put(b, "Bob");
        assertTrue(store.complete("run-5", "crypt", "normal", 9000, 61_000, who, "d100", "dungeon-clear"));
        assertFalse(store.complete("run-5", "crypt", "normal", 9001, 61_000, who, "d100", "dungeon-clear"));
        assertEquals(1, store.clearsIn(a, "crypt", "d100"));
        assertEquals(0, store.clearsIn(a, "crypt", "d101"));
        assertEquals(61_000, store.recordOf("crypt", "normal", a).orElseThrow().bestMs());
        assertEquals(2, store.claimsOf("run-5").size());
        assertEquals(1, store.pendingOf(a).size());
        assertFalse(store.abort("run-5", 10));
    }

    @Test
    void aSlowerClearKeepsTheBestTimeAndCountsTheClear() throws SQLException {
        for (int i = 0; i < 2; i++) {
            String id = "run-6-" + i;
            store.beginRun(row(id, "s1", List.of(a)), 0);
            store.activate(id, "i");
            store.complete(id, "crypt", "normal", 1000 + i, i == 0 ? 50_000 : 80_000, Map.of(a, "Alice"), "", "");
        }
        DungeonStore.Record r = store.recordOf("crypt", "normal", a).orElseThrow();
        assertEquals(50_000, r.bestMs());
        assertEquals(2, r.clears());
        assertEquals(0, store.claimsOf("run-6-0").size(), "no table means no claim");
    }

    @Test
    void fastestListsOneEntryPerPlayerInOrder() throws SQLException {
        store.beginRun(row("r7a", "s1", List.of(a)), 0);
        store.activate("r7a", "i");
        store.complete("r7a", "crypt", "normal", 1, 90_000, Map.of(a, "Alice"), "", "");
        store.beginRun(row("r7b", "s1", List.of(b)), 0);
        store.activate("r7b", "i");
        store.complete("r7b", "crypt", "normal", 2, 70_000, Map.of(b, "Bob"), "", "");
        List<DungeonStore.Record> top = store.fastest("crypt", "normal", 10);
        assertEquals(List.of("Bob", "Alice"), top.stream().map(DungeonStore.Record::name).toList());
    }

    @Test
    void aClaimCanBeAddedAndDoneOnlyOnce() throws SQLException {
        assertTrue(store.addClaim("run-8", a, "chest:1", "dungeon-chest"));
        assertFalse(store.addClaim("run-8", a, "chest:1", "dungeon-chest"));
        assertTrue(store.addClaim("run-8", b, "chest:1", "dungeon-chest"));
        assertTrue(store.markDone("run-8", a, "chest:1"));
        assertFalse(store.markDone("run-8", a, "chest:1"));
        store.reopen("run-8", a, "chest:1");
        assertTrue(store.markDone("run-8", a, "chest:1"));
    }

    @Test
    void concurrentClaimsHandOutOnce() throws Exception {
        store.addClaim("run-9", a, "final", "t");
        ExecutorService pool = Executors.newFixedThreadPool(8);
        AtomicInteger wins = new AtomicInteger();
        List<Future<?>> futures = new java.util.ArrayList<>();
        for (int i = 0; i < 8; i++) {
            futures.add(pool.submit(() -> {
                try {
                    if (store.markDone("run-9", a, "final")) {
                        wins.incrementAndGet();
                    }
                } catch (SQLException e) {
                    throw new IllegalStateException(e);
                }
            }));
        }
        for (Future<?> f : futures) {
            f.get();
        }
        pool.shutdown();
        assertEquals(1, wins.get());
    }

    @Test
    void unfinishedRunsAreFoundPerServer() throws SQLException {
        store.beginRun(row("mine", "s1", List.of(a)), 0);
        store.beginRun(row("other", "s2", List.of(b)), 0);
        store.beginRun(row("done", "s1", List.of(b)), 0);
        store.activate("done", "i");
        store.fail("done", 1, 1);
        assertEquals(List.of("mine"), store.unfinishedOf("s1").stream().map(DungeonStore.RunRow::id).toList());
    }
}
