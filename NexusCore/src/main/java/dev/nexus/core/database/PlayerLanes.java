package dev.nexus.core.database;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * One ordered queue of database work per player on top of the shared executor. Work for the same player runs one item
 * at a time in submission order; different players run in parallel. A player's entry is dropped when their queue
 * empties, so the map only holds players with work in flight.
 */
final class PlayerLanes {

    private final Executor executor;
    private final ConcurrentHashMap<UUID, CompletableFuture<?>> tails = new ConcurrentHashMap<>();

    PlayerLanes(Executor executor) {
        this.executor = executor;
    }

    <T> CompletableFuture<T> submit(UUID player, SqlSupplier<T> work) {
        @SuppressWarnings("unchecked")
        CompletableFuture<T>[] mine = new CompletableFuture[1];
        tails.compute(player, (id, previous) -> {
            CompletableFuture<Void> start = previous == null
                    ? CompletableFuture.completedFuture(null)
                    : previous.handle((value, error) -> null);
            mine[0] = start.thenApplyAsync(ignored -> {
                try {
                    return work.get();
                } catch (SQLException e) {
                    throw new CompletionException(e);
                }
            }, executor);
            return mine[0];
        });
        CompletableFuture<T> task = mine[0];
        task.whenComplete((value, error) -> tails.remove(player, task));
        return task;
    }

    /** Completes when the work queued for {@code player} so far has finished. */
    CompletableFuture<Void> idle(UUID player) {
        CompletableFuture<?> tail = tails.get(player);
        return tail == null ? CompletableFuture.completedFuture(null) : tail.handle((value, error) -> null);
    }

    /** Number of players with queued work (diagnostics). */
    int busyPlayers() {
        return tails.size();
    }

    /** Waits up to {@code timeoutMillis} for every queued player task; returns false on timeout. */
    boolean awaitAll(long timeoutMillis) {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (!tails.isEmpty()) {
            List<CompletableFuture<?>> pending = List.copyOf(tails.values());
            long left = deadline - System.currentTimeMillis();
            if (left <= 0) {
                return false;
            }
            try {
                CompletableFuture.allOf(pending.stream().map(f -> f.handle((v, e) -> null))
                        .toArray(CompletableFuture[]::new)).get(left, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (Exception e) {
                return tails.isEmpty();
            }
        }
        return true;
    }
}
