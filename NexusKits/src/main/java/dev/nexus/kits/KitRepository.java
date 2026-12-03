package dev.nexus.kits;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** When each player last claimed each kit: table {@code <prefix>kit_claims}. */
public final class KitRepository {

    /** Last claim time and number of claims of one kit by one player. */
    public record Usage(long lastClaim, int uses) {
    }

    private final DatabaseService db;
    private final String table;

    public KitRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("kit_claims");
        db.migrate("kits", List.of(Migration.of(1, "create kit claims table", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "uuid CHAR(36) NOT NULL, "
                        + "kit VARCHAR(32) NOT NULL, "
                        + "last_claim BIGINT NOT NULL, "
                        + "uses INT NOT NULL, "
                        + "PRIMARY KEY (uuid, kit))"))));
    }

    public CompletableFuture<Map<String, Usage>> load(UUID uuid) {
        return db.forPlayer(uuid).selectAsync("SELECT kit, last_claim, uses FROM " + table + " WHERE uuid = ?",
                rs -> Map.entry(rs.getString("kit"), new Usage(rs.getLong("last_claim"), rs.getInt("uses"))), uuid)
                .thenApply(rows -> {
                    Map<String, Usage> map = new HashMap<>();
                    rows.forEach(e -> map.put(e.getKey(), e.getValue()));
                    return map;
                });
    }

    public CompletableFuture<Void> save(UUID uuid, String kit, Usage usage) {
        String sql = db.type().upsert(table, List.of("uuid", "kit"), List.of("uuid", "kit", "last_claim", "uses"));
        return db.forPlayer(uuid).updateAsync(sql, uuid, kit, usage.lastClaim(), usage.uses()).thenApply(n -> null);
    }

    public CompletableFuture<Void> reset(UUID uuid, String kit) {
        if (kit == null) {
            return db.forPlayer(uuid).updateAsync("DELETE FROM " + table + " WHERE uuid = ?", uuid).thenApply(n -> null);
        }
        return db.forPlayer(uuid).updateAsync("DELETE FROM " + table + " WHERE uuid = ? AND kit = ?", uuid, kit).thenApply(n -> null);
    }
}
