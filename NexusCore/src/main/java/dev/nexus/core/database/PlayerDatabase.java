package dev.nexus.core.database;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Database access for one player's data, in order.
 * <p>
 * Every call made through the same player's {@code PlayerDatabase} (from any Nexus plugin) runs after the calls queued
 * before it have finished. That ordering is what stops a fast relog from loading old rows while the quit save is still
 * queued: with MySQL the shared pool runs several statements at once, so without it a load could overtake a save.
 * Calls for different players still run in parallel.
 * <p>
 * Obtain one with {@link DatabaseService#forPlayer(UUID)}. Use it for every read and write of rows that belong to one
 * player; use the plain {@link DatabaseService} methods for queries over many players (leaderboards, totals).
 *
 * @since 2.0
 */
@dev.nexus.core.api.ApiStatus.Experimental
public final class PlayerDatabase {

    private final DatabaseService db;
    private final UUID player;

    PlayerDatabase(DatabaseService db, UUID player) {
        this.db = db;
        this.player = player;
    }

    public UUID player() {
        return player;
    }

    public <T> CompletableFuture<T> queryAsync(SqlFunction<Connection, T> work) {
        return db.submitForPlayer(player, () -> db.query(work));
    }

    public CompletableFuture<Void> runAsync(SqlConsumer<Connection> work) {
        return db.submitForPlayer(player, () -> {
            db.run(work);
            return null;
        });
    }

    public <T> CompletableFuture<T> transactionAsync(SqlFunction<Connection, T> work) {
        return db.submitForPlayer(player, () -> db.transaction(work));
    }

    public CompletableFuture<Integer> updateAsync(String sql, Object... params) {
        return db.submitForPlayer(player, () -> db.update(sql, params));
    }

    public <T> CompletableFuture<List<T>> selectAsync(String sql, SqlFunction<ResultSet, T> mapper, Object... params) {
        return db.submitForPlayer(player, () -> db.select(sql, mapper, params));
    }

    public <T> CompletableFuture<Optional<T>> selectOneAsync(String sql, SqlFunction<ResultSet, T> mapper, Object... params) {
        return db.submitForPlayer(player, () -> {
            List<T> rows = new ArrayList<>(db.select(sql, mapper, params));
            return rows.isEmpty() ? Optional.<T>empty() : Optional.ofNullable(rows.getFirst());
        });
    }

    /**
     * Runs {@code work} in this player's order and waits for it (for shutdown saves). Earlier queued work for the player
     * finishes first, so an older autosave can never overwrite the state written here.
     *
     * @throws SQLException when the work fails or does not finish within {@code timeoutSeconds}
     */
    public void runBlocking(SqlConsumer<Connection> work, long timeoutSeconds) throws SQLException {
        try {
            runAsync(work).get(timeoutSeconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new SQLException("Interrupted while saving data of " + player, e);
        } catch (TimeoutException e) {
            throw new SQLException("Saving data of " + player + " took longer than " + timeoutSeconds + " seconds", e);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof java.util.concurrent.CompletionException && cause.getCause() != null) {
                cause = cause.getCause();
            }
            throw cause instanceof SQLException sql ? sql : new SQLException(cause);
        }
    }

    /** Completes once everything queued for this player so far has finished (successfully or not). */
    public CompletableFuture<Void> idle() {
        return db.playerIdle(player);
    }

    /** Binds parameters like {@link DatabaseService#bind(PreparedStatement, Object...)}. */
    public static void bind(PreparedStatement ps, Object... params) throws SQLException {
        DatabaseService.bind(ps, params);
    }
}
