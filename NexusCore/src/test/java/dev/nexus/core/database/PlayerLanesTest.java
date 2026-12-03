package dev.nexus.core.database;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Per-player ordering on a multi-threaded executor, as the MySQL pool runs it. */
class PlayerLanesTest {

    private final ExecutorService executor = Executors.newFixedThreadPool(8);
    private final PlayerLanes lanes = new PlayerLanes(executor);

    @AfterEach
    void stop() {
        executor.shutdownNow();
    }

    @Test
    void loadQueuedAfterSlowSaveSeesTheSave() throws Exception {
        UUID player = UUID.randomUUID();
        int[] row = {1};
        // The quit save is slow; the relog load is queued right after it.
        CompletableFuture<Void> save = lanes.submit(player, () -> {
            sleep(200);
            row[0] = 2;
            return null;
        });
        CompletableFuture<Integer> load = lanes.submit(player, () -> row[0]);
        assertEquals(2, load.get(5, TimeUnit.SECONDS));
        assertTrue(save.isDone());
    }

    @Test
    void manyTasksForOnePlayerRunInSubmissionOrder() throws Exception {
        UUID player = UUID.randomUUID();
        List<Integer> seen = new CopyOnWriteArrayList<>();
        CompletableFuture<?> last = null;
        for (int i = 0; i < 200; i++) {
            int n = i;
            last = lanes.submit(player, () -> {
                if (n % 17 == 0) {
                    sleep(2);
                }
                seen.add(n);
                return null;
            });
        }
        last.get(10, TimeUnit.SECONDS);
        for (int i = 0; i < 200; i++) {
            assertEquals(i, seen.get(i));
        }
        assertTrue(lanes.awaitAll(1000));
        assertEquals(0, lanes.busyPlayers());
    }

    @Test
    void differentPlayersRunInParallel() throws Exception {
        CountDownLatch both = new CountDownLatch(2);
        CompletableFuture<Boolean> a = lanes.submit(UUID.randomUUID(), () -> {
            both.countDown();
            return awaitLatch(both);
        });
        CompletableFuture<Boolean> b = lanes.submit(UUID.randomUUID(), () -> {
            both.countDown();
            return awaitLatch(both);
        });
        assertTrue(a.get(5, TimeUnit.SECONDS));
        assertTrue(b.get(5, TimeUnit.SECONDS));
    }

    @Test
    void aFailedTaskDoesNotBlockTheNextOne() throws Exception {
        UUID player = UUID.randomUUID();
        CompletableFuture<Object> failed = lanes.submit(player, () -> {
            throw new SQLException("boom");
        });
        CompletableFuture<String> next = lanes.submit(player, () -> "ok");
        assertEquals("ok", next.get(5, TimeUnit.SECONDS));
        assertThrows(Exception.class, () -> failed.get(1, TimeUnit.SECONDS));
    }

    @Test
    void idleWaitsForQueuedWork() throws Exception {
        UUID player = UUID.randomUUID();
        boolean[] done = {false};
        lanes.submit(player, () -> {
            sleep(100);
            done[0] = true;
            return null;
        });
        lanes.idle(player).get(5, TimeUnit.SECONDS);
        assertTrue(done[0]);
    }

    private static boolean awaitLatch(CountDownLatch latch) {
        try {
            return latch.await(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
