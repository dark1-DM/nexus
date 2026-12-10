package dev.nexus.mobs;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/** Tables {@code mobs_spawners} and {@code mobs_kills}. */
public final class MobStore {

    public record SpawnerRow(String id, String def, String world, int x, int y, int z, int radius, int max, int cooldownSeconds, int activationRange) {
    }

    private final DatabaseService db;
    private final String spawners;
    private final String kills;

    public MobStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.spawners = db.table("mobs_spawners");
        this.kills = db.table("mobs_kills");
        db.migrate("mobs", List.of(Migration.of(1, "create mob tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + spawners + " (id VARCHAR(32) NOT NULL PRIMARY KEY, def VARCHAR(32) NOT NULL, world VARCHAR(100) NOT NULL, "
                        + "x INT NOT NULL, y INT NOT NULL, z INT NOT NULL, radius INT NOT NULL, max_alive INT NOT NULL, cooldown_seconds INT NOT NULL, "
                        + "activation_range INT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + kills + " (id " + d.type().autoIncrementPrimaryKey() + ", def VARCHAR(32) NOT NULL, player CHAR(36) NOT NULL, "
                        + "world VARCHAR(100) NOT NULL, x INT NOT NULL, y INT NOT NULL, z INT NOT NULL, killed_at BIGINT NOT NULL)",
                "CREATE INDEX " + d.table("idx_mobs_kills_player") + " ON " + kills + " (player, def)",
                "CREATE INDEX " + d.table("idx_mobs_kills_time") + " ON " + kills + " (killed_at)"))));
    }

    public void saveSpawner(SpawnerRow s) throws SQLException {
        db.update(db.type().upsert(spawners, List.of("id"), List.of("id", "def", "world", "x", "y", "z", "radius", "max_alive", "cooldown_seconds", "activation_range")),
                s.id(), s.def(), s.world(), s.x(), s.y(), s.z(), s.radius(), s.max(), s.cooldownSeconds(), s.activationRange());
    }

    public boolean deleteSpawner(String id) throws SQLException {
        return db.update("DELETE FROM " + spawners + " WHERE id = ?", id) > 0;
    }

    public List<SpawnerRow> spawners() throws SQLException {
        return db.select("SELECT id, def, world, x, y, z, radius, max_alive, cooldown_seconds, activation_range FROM " + spawners + " ORDER BY id",
                rs -> new SpawnerRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7),
                        rs.getInt(8), rs.getInt(9), rs.getInt(10)));
    }

    public void recordKill(String def, UUID player, String world, int x, int y, int z, long now) throws SQLException {
        db.update("INSERT INTO " + kills + " (def, player, world, x, y, z, killed_at) VALUES (?, ?, ?, ?, ?, ?, ?)", def, player.toString(), world, x, y, z, now);
    }

    public int kills(UUID player, String def) throws SQLException {
        return db.selectOne("SELECT COUNT(*) FROM " + kills + " WHERE player = ?" + (def == null ? "" : " AND def = ?"), rs -> rs.getInt(1),
                def == null ? new Object[]{player.toString()} : new Object[]{player.toString(), def}).orElse(0);
    }

    public int purgeKills(long olderThan) throws SQLException {
        return db.update("DELETE FROM " + kills + " WHERE killed_at < ?", olderThan);
    }

    public int killCount() throws SQLException {
        return db.selectOne("SELECT COUNT(*) FROM " + kills, rs -> rs.getInt(1)).orElse(0);
    }
}
