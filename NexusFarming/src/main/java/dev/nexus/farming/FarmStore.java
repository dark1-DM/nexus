package dev.nexus.farming;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code farming_crops}, {@code farming_devices} and {@code farming_stats}. */
public final class FarmStore {

    public record DeviceRow(String world, int x, int y, int z, String type, UUID owner) {
    }

    public record Stat(String crop, long harvested, String bestTier) {
    }

    private final DatabaseService db;
    private final String crops;
    private final String devices;
    private final String stats;

    public FarmStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.crops = db.table("farming_crops");
        this.devices = db.table("farming_devices");
        this.stats = db.table("farming_stats");
        db.migrate("farming", List.of(Migration.of(1, "create farming tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + crops + " (id " + d.type().autoIncrementPrimaryKey() + ", world VARCHAR(64) NOT NULL, x INT NOT NULL, y INT NOT NULL, z INT NOT NULL, "
                        + "crop VARCHAR(32) NOT NULL, owner CHAR(36) NOT NULL, planted_at BIGINT NOT NULL, progress DOUBLE NOT NULL, last_update BIGINT NOT NULL, "
                        + "fert_speed DOUBLE NOT NULL DEFAULT 0, fert_quality INT NOT NULL DEFAULT 0, fert_yield DOUBLE NOT NULL DEFAULT 0)",
                "CREATE UNIQUE INDEX idx_" + crops + "_pos ON " + crops + " (world, x, y, z)",
                "CREATE TABLE IF NOT EXISTS " + devices + " (world VARCHAR(64) NOT NULL, x INT NOT NULL, y INT NOT NULL, z INT NOT NULL, type VARCHAR(32) NOT NULL, "
                        + "owner CHAR(36) NOT NULL, PRIMARY KEY (world, x, y, z))",
                "CREATE TABLE IF NOT EXISTS " + stats + " (player CHAR(36) NOT NULL, crop VARCHAR(32) NOT NULL, harvested BIGINT NOT NULL DEFAULT 0, best_tier VARCHAR(32) NOT NULL DEFAULT '', "
                        + "PRIMARY KEY (player, crop))"))));
    }

    public List<Plot> loadPlots() throws SQLException {
        return db.select("SELECT id, world, x, y, z, crop, owner, planted_at, progress, last_update, fert_speed, fert_quality, fert_yield FROM " + crops,
                rs -> new Plot(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getString(6), UUID.fromString(rs.getString(7)), rs.getLong(8),
                        rs.getDouble(9), rs.getLong(10), rs.getDouble(11), rs.getInt(12), rs.getDouble(13)));
    }

    public List<DeviceRow> loadDevices() throws SQLException {
        return db.select("SELECT world, x, y, z, type, owner FROM " + devices,
                rs -> new DeviceRow(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getString(5), UUID.fromString(rs.getString(6))));
    }

    /** Blocking insert so the plot has its id before the player can act on it again. Returns 0 when the position is already taken. */
    public long insert(String world, int x, int y, int z, String crop, UUID owner, long now) throws SQLException {
        return db.query(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + crops + " (world, x, y, z, crop, owner, planted_at, progress, last_update) VALUES (?,?,?,?,?,?,?,0,?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                DatabaseService.bind(ps, world, x, y, z, crop, owner.toString(), now, now);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    return keys.next() ? keys.getLong(1) : 0L;
                }
            } catch (SQLException e) {
                try (PreparedStatement chk = c.prepareStatement("SELECT 1 FROM " + crops + " WHERE world = ? AND x = ? AND y = ? AND z = ?")) {
                    DatabaseService.bind(chk, world, x, y, z);
                    try (ResultSet rs = chk.executeQuery()) {
                        if (rs.next()) {
                            return 0L;
                        }
                    }
                }
                throw e;
            }
        });
    }

    /** Blocking delete: a harvest is only paid out once this has returned true. */
    public boolean delete(long id) throws SQLException {
        return db.update("DELETE FROM " + crops + " WHERE id = ?", id) > 0;
    }

    public void saveAll(List<Plot> plots) throws SQLException {
        if (plots.isEmpty()) {
            return;
        }
        db.run(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + crops + " SET progress = ?, last_update = ?, fert_speed = ?, fert_quality = ?, fert_yield = ? WHERE id = ?")) {
                for (Plot p : plots) {
                    DatabaseService.bind(ps, p.progress, p.lastUpdate, p.fertSpeed, p.fertQuality, p.fertYield, p.id);
                    ps.addBatch();
                }
                ps.executeBatch();
            }
        });
    }

    public void addDevice(String world, int x, int y, int z, String type, UUID owner) throws SQLException {
        db.update(db.type().upsert(devices, List.of("world", "x", "y", "z"), List.of("world", "x", "y", "z", "type", "owner")), world, x, y, z, type, owner.toString());
    }

    public void removeDevice(String world, int x, int y, int z) throws SQLException {
        db.update("DELETE FROM " + devices + " WHERE world = ? AND x = ? AND y = ? AND z = ?", world, x, y, z);
    }

    public CompletableFuture<Void> recordHarvest(UUID player, String crop, String tier, int tierRank, java.util.function.ToIntFunction<String> rankOf) {
        return db.runAsync(c -> {
            String best = tier;
            try (PreparedStatement ps = c.prepareStatement("SELECT best_tier FROM " + stats + " WHERE player = ? AND crop = ?")) {
                DatabaseService.bind(ps, player.toString(), crop);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next() && rankOf.applyAsInt(rs.getString(1)) >= tierRank) {
                        best = rs.getString(1);
                    }
                }
            }
            String sql = db.type().upsert(stats, List.of("player", "crop"), List.of("player", "crop", "harvested", "best_tier"));
            // upsert replaces the whole row, so the running total is written explicitly below
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + stats + " SET harvested = harvested + 1, best_tier = ? WHERE player = ? AND crop = ?")) {
                DatabaseService.bind(ps, best, player.toString(), crop);
                if (ps.executeUpdate() == 0) {
                    try (PreparedStatement ins = c.prepareStatement(sql)) {
                        DatabaseService.bind(ins, player.toString(), crop, 1L, best);
                        ins.executeUpdate();
                    }
                }
            }
        });
    }

    public List<Stat> stats(UUID player) throws SQLException {
        return db.select("SELECT crop, harvested, best_tier FROM " + stats + " WHERE player = ? ORDER BY crop",
                rs -> new Stat(rs.getString(1), rs.getLong(2), rs.getString(3)), player.toString());
    }

    public List<String> allCropsPlanted() throws SQLException {
        return new ArrayList<>(db.select("SELECT DISTINCT crop FROM " + crops, rs -> rs.getString(1)));
    }
}
