package dev.nexus.instances;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import org.bukkit.Bukkit;
import org.bukkit.Location;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tables {@code instances} (history and crash recovery) and {@code instance_returns} (where each player goes back to). */
public final class InstanceStore {

    public record Return(UUID player, String instanceId, String world, double x, double y, double z, float yaw, float pitch) {
        public Location toLocation() {
            var w = Bukkit.getWorld(world);
            return w == null ? null : new Location(w, x, y, z, yaw, pitch);
        }
    }

    private final DatabaseService db;
    private final String instances;
    private final String returns;

    public InstanceStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.instances = db.table("instances");
        this.returns = db.table("instance_returns");
        db.migrate("instances", List.of(Migration.of(1, "create instance tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + instances + " (id VARCHAR(32) NOT NULL PRIMARY KEY, server VARCHAR(32) NOT NULL, template VARCHAR(64) NOT NULL, "
                        + "state VARCHAR(16) NOT NULL, owner CHAR(36) NULL, created_at BIGINT NOT NULL, closed_at BIGINT NOT NULL, close_reason VARCHAR(32) NOT NULL)",
                "CREATE INDEX " + d.table("idx_instances_state") + " ON " + instances + " (server, state)",
                "CREATE TABLE IF NOT EXISTS " + returns + " (player CHAR(36) NOT NULL PRIMARY KEY, instance_id VARCHAR(32) NOT NULL, world VARCHAR(100) NOT NULL, "
                        + "x DOUBLE NOT NULL, y DOUBLE NOT NULL, z DOUBLE NOT NULL, yaw FLOAT NOT NULL, pitch FLOAT NOT NULL)"))));
    }

    public void open(Instance i, String server) throws SQLException {
        db.update(db.type().upsert(instances, List.of("id"), List.of("id", "server", "template", "state", "owner", "created_at", "closed_at", "close_reason")),
                i.id(), server, i.template().name(), "open", i.owner() == null ? null : i.owner().toString(), i.createdAt(), 0L, "");
    }

    public void close(String id, long now, String reason) throws SQLException {
        db.update("UPDATE " + instances + " SET state = 'closed', closed_at = ?, close_reason = ? WHERE id = ?", now, reason, id);
    }

    /** Instances this server still has marked open, left over from a crash or an unclean stop. */
    public List<String> openOnServer(String server) throws SQLException {
        return db.select("SELECT id FROM " + instances + " WHERE server = ? AND state = 'open'", rs -> rs.getString(1), server);
    }

    public int count(String server, String state) throws SQLException {
        return db.selectOne("SELECT COUNT(*) FROM " + instances + " WHERE server = ? AND state = ?", rs -> rs.getInt(1), server, state).orElse(0);
    }

    public void saveReturn(UUID player, String instanceId, Location loc) throws SQLException {
        db.update(db.type().upsert(returns, List.of("player"), List.of("player", "instance_id", "world", "x", "y", "z", "yaw", "pitch")),
                player.toString(), instanceId, loc.getWorld().getName(), loc.getX(), loc.getY(), loc.getZ(), loc.getYaw(), loc.getPitch());
    }

    public Optional<Return> returnOf(UUID player) throws SQLException {
        return db.selectOne("SELECT instance_id, world, x, y, z, yaw, pitch FROM " + returns + " WHERE player = ?",
                rs -> new Return(player, rs.getString(1), rs.getString(2), rs.getDouble(3), rs.getDouble(4), rs.getDouble(5), rs.getFloat(6), rs.getFloat(7)),
                player.toString());
    }

    public void clearReturn(UUID player) throws SQLException {
        db.update("DELETE FROM " + returns + " WHERE player = ?", player.toString());
    }

    public int returnCount() throws SQLException {
        return db.selectOne("SELECT COUNT(*) FROM " + returns, rs -> rs.getInt(1)).orElse(0);
    }
}
