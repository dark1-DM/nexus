package dev.nexus.cosmetics;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Table {@code <prefix>cosmetics_owned}: cosmetics a player unlocked by buying them or from an admin/reward
 * (cosmetics owned through a permission or free ones are not stored). What a player wears and their "hide others"
 * choice live in NexusCore's player data store (namespace {@code cosmetics}). Everything runs off the main thread.
 */
public final class CosmeticRepository {

    /** One unlock, for admin views. */
    public record Owned(String cosmetic, String source, long unlockedAt) {
    }

    private final DatabaseService db;
    private final String table;

    public CosmeticRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("cosmetics_owned");
        db.migrate("cosmetics", List.of(Migration.of(1, "create owned cosmetics", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "uuid CHAR(36) NOT NULL, "
                        + "cosmetic VARCHAR(48) NOT NULL, "
                        + "source VARCHAR(16) NOT NULL, "
                        + "unlocked_at BIGINT NOT NULL, "
                        + "PRIMARY KEY (uuid, cosmetic))"))));
    }

    public CompletableFuture<Set<String>> owned(UUID uuid) {
        return db.forPlayer(uuid).selectAsync("SELECT cosmetic FROM " + table + " WHERE uuid = ?", rs -> rs.getString(1), uuid)
                .thenApply(HashSet::new);
    }

    public CompletableFuture<List<Owned>> details(UUID uuid) {
        return db.forPlayer(uuid).selectAsync("SELECT cosmetic, source, unlocked_at FROM " + table + " WHERE uuid = ? ORDER BY unlocked_at",
                rs -> new Owned(rs.getString(1), rs.getString(2), rs.getLong(3)), uuid);
    }

    /** Stores an unlock. Completes with false when the player already had it. */
    public CompletableFuture<Boolean> add(UUID uuid, String cosmetic, String source) {
        return db.forPlayer(uuid).transactionAsync(conn -> {
            try (var ps = conn.prepareStatement("SELECT 1 FROM " + table + " WHERE uuid = ? AND cosmetic = ?")) {
                DatabaseService.bind(ps, uuid.toString(), cosmetic);
                try (var rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return false;
                    }
                }
            }
            try (var ps = conn.prepareStatement("INSERT INTO " + table + " (uuid, cosmetic, source, unlocked_at) VALUES (?, ?, ?, ?)")) {
                DatabaseService.bind(ps, uuid.toString(), cosmetic, source, System.currentTimeMillis());
                ps.executeUpdate();
            }
            return true;
        });
    }

    /** Removes an unlock. Completes with false when there was none. */
    public CompletableFuture<Boolean> remove(UUID uuid, String cosmetic) {
        return db.forPlayer(uuid).updateAsync("DELETE FROM " + table + " WHERE uuid = ? AND cosmetic = ?", uuid, cosmetic).thenApply(n -> n > 0);
    }

    /** How many players unlocked each cosmetic (admin statistics). */
    public CompletableFuture<List<Object[]>> counts() {
        return db.selectAsync("SELECT cosmetic, COUNT(*) FROM " + table + " GROUP BY cosmetic",
                rs -> new Object[]{rs.getString(1), rs.getInt(2)});
    }
}
