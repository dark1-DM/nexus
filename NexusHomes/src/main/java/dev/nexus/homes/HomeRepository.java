package dev.nexus.homes;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import dev.nexus.core.util.StoredLocation;
import org.bukkit.Material;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Home storage in the shared Nexus database (table {@code <prefix>homes}). */
public final class HomeRepository {

    private final DatabaseService db;
    private final String table;
    private final String shared;

    public HomeRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("homes");
        this.shared = db.table("homes_shared");
        db.migrate("homes", List.of(Migration.of(1, "create homes table", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "owner CHAR(36) NOT NULL, "
                        + "name_key VARCHAR(32) NOT NULL, "
                        + "name VARCHAR(32) NOT NULL, "
                        + "world VARCHAR(64) NOT NULL, "
                        + "x DOUBLE NOT NULL, y DOUBLE NOT NULL, z DOUBLE NOT NULL, "
                        + "yaw FLOAT NOT NULL, pitch FLOAT NOT NULL, "
                        + "icon VARCHAR(64) NOT NULL, "
                        + "created_at BIGINT NOT NULL, "
                        + "PRIMARY KEY (owner, name_key))")),
                Migration.of(2, "shared homes (Stage 5)", db, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + shared + " ("
                                + "owner CHAR(36) NOT NULL, "
                                + "name_key VARCHAR(32) NOT NULL, "
                                + "player CHAR(36) NOT NULL, "
                                + "shared_at BIGINT NOT NULL, "
                                + "PRIMARY KEY (owner, name_key, player))",
                        "CREATE INDEX " + d.table("idx_homes_shared_player") + " ON " + shared + " (player)"))));
    }

    // ---- shared homes (Stage 5) ----

    /** Homes other players shared with {@code player}. */
    public CompletableFuture<List<Home>> sharedWith(UUID player) {
        return db.forPlayer(player).selectAsync("SELECT h.* FROM " + table + " h JOIN " + shared
                + " s ON h.owner = s.owner AND h.name_key = s.name_key WHERE s.player = ? ORDER BY s.shared_at",
                HomeRepository::map, player);
    }

    /** Players a home is shared with. */
    public CompletableFuture<List<UUID>> sharesOf(UUID owner, String name) {
        return db.forPlayer(owner).selectAsync("SELECT player FROM " + shared + " WHERE owner = ? AND name_key = ?",
                rs -> UUID.fromString(rs.getString(1)), owner, Home.key(name));
    }

    public CompletableFuture<Integer> share(UUID owner, String name, UUID player) {
        String sql = db.type().upsert(shared, List.of("owner", "name_key", "player"),
                List.of("owner", "name_key", "player", "shared_at"));
        return db.forPlayer(owner).updateAsync(sql, owner, Home.key(name), player, System.currentTimeMillis());
    }

    public CompletableFuture<Integer> unshare(UUID owner, String name, UUID player) {
        return db.forPlayer(owner).updateAsync("DELETE FROM " + shared + " WHERE owner = ? AND name_key = ? AND player = ?",
                owner, Home.key(name), player);
    }

    public CompletableFuture<List<Home>> load(UUID owner) {
        return db.forPlayer(owner).selectAsync("SELECT * FROM " + table + " WHERE owner = ? ORDER BY created_at", HomeRepository::map, owner);
    }

    public CompletableFuture<Integer> count(UUID owner) {
        return db.forPlayer(owner).selectOneAsync("SELECT COUNT(*) FROM " + table + " WHERE owner = ?", rs -> rs.getInt(1), owner)
                .thenApply(o -> o.orElse(0));
    }

    public CompletableFuture<Void> save(Home home) {
        String sql = db.type().upsert(table, List.of("owner", "name_key"),
                List.of("owner", "name_key", "name", "world", "x", "y", "z", "yaw", "pitch", "icon", "created_at"));
        StoredLocation l = home.location();
        return db.forPlayer(home.owner()).updateAsync(sql, home.owner(), home.key(), home.name(), l.world(), l.x(), l.y(), l.z(), l.yaw(), l.pitch(),
                home.icon().name(), home.createdAt()).thenApply(n -> null);
    }

    public CompletableFuture<Void> rename(UUID owner, String oldName, String newName) {
        db.forPlayer(owner).updateAsync("UPDATE " + shared + " SET name_key = ? WHERE owner = ? AND name_key = ?",
                Home.key(newName), owner, Home.key(oldName));
        return db.forPlayer(owner).updateAsync("UPDATE " + table + " SET name = ?, name_key = ? WHERE owner = ? AND name_key = ?",
                newName, Home.key(newName), owner, Home.key(oldName)).thenApply(n -> null);
    }

    public CompletableFuture<Void> delete(UUID owner, String name) {
        db.forPlayer(owner).updateAsync("DELETE FROM " + shared + " WHERE owner = ? AND name_key = ?", owner, Home.key(name));
        return db.forPlayer(owner).updateAsync("DELETE FROM " + table + " WHERE owner = ? AND name_key = ?", owner, Home.key(name))
                .thenApply(n -> null);
    }

    private static Home map(ResultSet rs) throws SQLException {
        Material icon = Material.matchMaterial(rs.getString("icon"));
        return new Home(UUID.fromString(rs.getString("owner")), rs.getString("name"),
                new StoredLocation(rs.getString("world"), rs.getDouble("x"), rs.getDouble("y"), rs.getDouble("z"),
                        rs.getFloat("yaw"), rs.getFloat("pitch")),
                icon == null ? Material.RED_BED : icon, rs.getLong("created_at"));
    }
}
