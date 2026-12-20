package dev.nexus.mines;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;

/** Table {@code mines_state}: where each mine is and when it was last reset. */
public final class MineStore {

    private final DatabaseService db;
    private final String table;

    public MineStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("mines_state");
        db.migrate("mines", List.of(Migration.of(1, "create mines table", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " (id VARCHAR(32) NOT NULL PRIMARY KEY, world VARCHAR(64) NOT NULL, x1 INT NOT NULL, y1 INT NOT NULL, z1 INT NOT NULL, "
                        + "x2 INT NOT NULL, y2 INT NOT NULL, z2 INT NOT NULL, tbl VARCHAR(32) NOT NULL, reset_minutes INT NOT NULL, reset_percent INT NOT NULL, "
                        + "exit_set INT NOT NULL DEFAULT 0, exit_x DOUBLE NOT NULL DEFAULT 0, exit_y DOUBLE NOT NULL DEFAULT 0, exit_z DOUBLE NOT NULL DEFAULT 0, "
                        + "last_reset BIGINT NOT NULL, mined INT NOT NULL DEFAULT 0, resetting INT NOT NULL DEFAULT 0)"))));
    }

    public List<Mine> loadAll() throws SQLException {
        return db.select("SELECT id, world, x1, y1, z1, x2, y2, z2, tbl, reset_minutes, reset_percent, exit_set, exit_x, exit_y, exit_z, last_reset, mined, resetting FROM " + table, rs -> {
            Mine m = new Mine(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getInt(8), rs.getString(9), rs.getInt(10), rs.getInt(11));
            m.hasExit = rs.getInt(12) != 0;
            m.exitX = rs.getDouble(13);
            m.exitY = rs.getDouble(14);
            m.exitZ = rs.getDouble(15);
            m.lastReset = rs.getLong(16);
            m.mined = rs.getInt(17);
            m.resetting = rs.getInt(18) != 0;
            return m;
        });
    }

    public void insert(Mine m) throws SQLException {
        db.update("INSERT INTO " + table + " (id, world, x1, y1, z1, x2, y2, z2, tbl, reset_minutes, reset_percent, exit_set, exit_x, exit_y, exit_z, last_reset, mined, resetting) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                m.id, m.world, m.minX, m.minY, m.minZ, m.maxX, m.maxY, m.maxZ, m.table, m.resetMinutes, m.resetPercent, m.hasExit ? 1 : 0, m.exitX, m.exitY, m.exitZ, m.lastReset, m.mined, m.resetting ? 1 : 0);
    }

    public void delete(String id) throws SQLException {
        db.update("DELETE FROM " + table + " WHERE id = ?", id);
    }

    public void saveState(Mine m) throws SQLException {
        db.update("UPDATE " + table + " SET last_reset = ?, mined = ?, resetting = ?, tbl = ?, reset_minutes = ?, reset_percent = ?, exit_set = ?, exit_x = ?, exit_y = ?, exit_z = ? WHERE id = ?",
                m.lastReset, m.mined, m.resetting ? 1 : 0, m.table, m.resetMinutes, m.resetPercent, m.hasExit ? 1 : 0, m.exitX, m.exitY, m.exitZ, m.id);
    }
}
