package dev.nexus.warps;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import dev.nexus.core.util.StoredLocation;
import org.bukkit.Material;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Warp storage in the shared Nexus database (table {@code <prefix>warps}). */
public final class WarpRepository {

    private static final List<String> COLUMNS = List.of("name_key", "name", "owner", "owner_name", "world", "x", "y", "z",
            "yaw", "pitch", "icon", "description", "public_warp", "permission", "visits", "created_at", "category", "cost");

    private final DatabaseService db;
    private final String table;

    public WarpRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("warps");
        db.migrate("warps", List.of(Migration.of(1, "create warps table", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "name_key VARCHAR(32) NOT NULL PRIMARY KEY, "
                        + "name VARCHAR(32) NOT NULL, "
                        + "owner CHAR(36) NULL, "
                        + "owner_name VARCHAR(16) NULL, "
                        + "world VARCHAR(64) NOT NULL, "
                        + "x DOUBLE NOT NULL, y DOUBLE NOT NULL, z DOUBLE NOT NULL, "
                        + "yaw FLOAT NOT NULL, pitch FLOAT NOT NULL, "
                        + "icon VARCHAR(64) NOT NULL, "
                        + "description VARCHAR(256) NOT NULL, "
                        + "public_warp INT NOT NULL, "
                        + "permission VARCHAR(128) NULL, "
                        + "visits BIGINT NOT NULL, "
                        + "created_at BIGINT NOT NULL)",
                "CREATE INDEX " + d.table("warps_owner_idx") + " ON " + table + " (owner)")),
                // Phase 2: categories and visit prices. Existing warps keep everything and start in the default category.
                Migration.of(2, "add category and cost", db, d -> List.of(
                        "ALTER TABLE " + table + " ADD COLUMN category VARCHAR(32) NULL",
                        "ALTER TABLE " + table + " ADD COLUMN cost DOUBLE NOT NULL DEFAULT 0"))));
    }

    /** Loads all warps synchronously (called once on enable). */
    public List<Warp> loadAll() throws SQLException {
        return db.select("SELECT * FROM " + table + " ORDER BY created_at", WarpRepository::map);
    }

    public CompletableFuture<Void> save(Warp w) {
        String sql = db.type().upsert(table, List.of("name_key"), COLUMNS);
        StoredLocation l = w.location();
        return db.updateAsync(sql, w.key(), w.name(), w.owner(), w.ownerName(), l.world(), l.x(), l.y(), l.z(), l.yaw(),
                l.pitch(), w.icon().name(), w.description(), w.isPublic() ? 1 : 0, w.permission(), w.visits(),
                w.createdAt(), w.category(), w.cost()).thenApply(n -> null);
    }

    public CompletableFuture<Void> rename(String oldName, String newName) {
        return db.updateAsync("UPDATE " + table + " SET name = ?, name_key = ? WHERE name_key = ?",
                newName, Warp.key(newName), Warp.key(oldName)).thenApply(n -> null);
    }

    public CompletableFuture<Void> delete(String name) {
        return db.updateAsync("DELETE FROM " + table + " WHERE name_key = ?", Warp.key(name)).thenApply(n -> null);
    }

    public CompletableFuture<Void> addVisit(String name) {
        return db.updateAsync("UPDATE " + table + " SET visits = visits + 1 WHERE name_key = ?", Warp.key(name))
                .thenApply(n -> null);
    }

    private static Warp map(ResultSet rs) throws SQLException {
        Material icon = Material.matchMaterial(rs.getString("icon"));
        String owner = rs.getString("owner");
        return new Warp(rs.getString("name"), owner == null ? null : UUID.fromString(owner), rs.getString("owner_name"),
                new StoredLocation(rs.getString("world"), rs.getDouble("x"), rs.getDouble("y"), rs.getDouble("z"),
                        rs.getFloat("yaw"), rs.getFloat("pitch")),
                icon == null ? Material.ENDER_PEARL : icon, rs.getString("description"), rs.getInt("public_warp") != 0,
                rs.getString("permission"), rs.getLong("visits"), rs.getLong("created_at"),
                rs.getString("category"), rs.getDouble("cost"));
    }
}
