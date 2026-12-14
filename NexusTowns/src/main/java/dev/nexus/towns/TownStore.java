package dev.nexus.towns;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

/** Tables tw_towns, tw_residents (a player lives in one town), tw_plots, tw_tax (one row per town, period and payer) and tw_log. */
public final class TownStore {

    private final DatabaseService db;
    public final String towns;
    public final String residents;
    public final String plots;
    public final String tax;
    public final String log;

    public TownStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.towns = db.table("tw_towns");
        this.residents = db.table("tw_residents");
        this.plots = db.table("tw_plots");
        this.tax = db.table("tw_tax");
        this.log = db.table("tw_log");
        db.migrate("towns", List.of(Migration.of(1, "create town tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + towns + " (id CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(24) NOT NULL, mayor CHAR(36) NOT NULL, created BIGINT NOT NULL, "
                        + "is_open INT NOT NULL, tax BIGINT NOT NULL, treasury BIGINT NOT NULL, home_world VARCHAR(64) NOT NULL, home_x INT NOT NULL, home_z INT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + residents + " (player CHAR(36) NOT NULL PRIMARY KEY, town CHAR(36) NOT NULL, name VARCHAR(32) NOT NULL, role VARCHAR(10) NOT NULL, "
                        + "joined BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + plots + " (pkey VARCHAR(80) NOT NULL PRIMARY KEY, town CHAR(36) NOT NULL, owner CHAR(36), price BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + tax + " (town CHAR(36) NOT NULL, period BIGINT NOT NULL, player CHAR(36) NOT NULL, cents BIGINT NOT NULL, PRIMARY KEY (town, period, player))",
                "CREATE TABLE IF NOT EXISTS " + log + " (id " + d.type().autoIncrementPrimaryKey() + ", town CHAR(36) NOT NULL, kind VARCHAR(12) NOT NULL, player CHAR(36), cents BIGINT NOT NULL, at BIGINT NOT NULL)"))));
    }

    public DatabaseService db() {
        return db;
    }

    public static int exec(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement st = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                st.setObject(i + 1, params[i]);
            }
            return st.executeUpdate();
        }
    }

    public void load(java.util.Map<UUID, Town> out) throws SQLException {
        out.clear();
        for (Town t : db.select("SELECT id, name, mayor, created, is_open, tax, treasury, home_world, home_x, home_z FROM " + towns,
                rs -> {
                    Town town = new Town(UUID.fromString(rs.getString(1)), rs.getString(2), UUID.fromString(rs.getString(3)), rs.getLong(4), rs.getInt(5) != 0, rs.getLong(6), rs.getLong(7));
                    town.home(rs.getString(8), rs.getInt(9), rs.getInt(10));
                    return town;
                })) {
            out.put(t.id(), t);
        }
        for (var r : db.select("SELECT town, player, name, role, joined FROM " + residents,
                rs -> new Object[]{rs.getString(1), new Town.Resident(UUID.fromString(rs.getString(2)), rs.getString(3), Town.Role.valueOf(rs.getString(4)), rs.getLong(5))})) {
            Town t = out.get(UUID.fromString((String) r[0]));
            if (t != null) {
                Town.Resident res = (Town.Resident) r[1];
                t.residents().put(res.id(), res);
            }
        }
        for (var p : db.select("SELECT town, pkey, owner, price FROM " + plots,
                rs -> new Object[]{rs.getString(1), new Town.Plot(rs.getString(2), rs.getString(3) == null ? null : UUID.fromString(rs.getString(3)), rs.getLong(4))})) {
            Town t = out.get(UUID.fromString((String) p[0]));
            if (t != null) {
                Town.Plot plot = (Town.Plot) p[1];
                t.plots().put(plot.key(), plot);
            }
        }
    }

    /** Current treasuries from the database (another server may have changed them). */
    public java.util.Map<UUID, Long> treasuries() throws SQLException {
        java.util.Map<UUID, Long> out = new java.util.HashMap<>();
        db.select("SELECT id, treasury FROM " + towns, rs -> {
            out.put(UUID.fromString(rs.getString(1)), rs.getLong(2));
            return 0;
        });
        return out;
    }

    public long totalTreasury() throws SQLException {
        return db.selectOne("SELECT COALESCE(SUM(treasury), 0) FROM " + towns, rs -> rs.getLong(1)).orElse(0L);
    }

    public void log(Connection c, UUID town, String kind, UUID player, long cents) throws SQLException {
        exec(c, "INSERT INTO " + log + " (town, kind, player, cents, at) VALUES (?, ?, ?, ?, ?)", town.toString(), kind, player == null ? null : player.toString(), cents, System.currentTimeMillis());
    }

    public record LogLine(String kind, String player, long cents, long at) {
    }

    public List<LogLine> history(UUID town, int limit) throws SQLException {
        return db.select("SELECT kind, player, cents, at FROM " + log + " WHERE town = ? ORDER BY id DESC LIMIT " + limit,
                rs -> new LogLine(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getLong(4)), town.toString());
    }
}
