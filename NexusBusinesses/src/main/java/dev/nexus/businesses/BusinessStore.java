package dev.nexus.businesses;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Tables bz_businesses, bz_employees (a player works for one business) and bz_pay (one row per business, period and employee). */
public final class BusinessStore {

    private final DatabaseService db;
    public final String businesses;
    public final String employees;
    public final String pay;

    public BusinessStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.businesses = db.table("bz_businesses");
        this.employees = db.table("bz_employees");
        this.pay = db.table("bz_pay");
        db.migrate("businesses", List.of(Migration.of(1, "create business tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + businesses + " (id CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(24) NOT NULL, owner CHAR(36) NOT NULL, owner_name VARCHAR(32) NOT NULL, "
                        + "created BIGINT NOT NULL, hiring INT NOT NULL, turnover BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + employees + " (player CHAR(36) NOT NULL PRIMARY KEY, business CHAR(36) NOT NULL, name VARCHAR(32) NOT NULL, salary BIGINT NOT NULL, joined BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + pay + " (business CHAR(36) NOT NULL, period BIGINT NOT NULL, player CHAR(36) NOT NULL, cents BIGINT NOT NULL, PRIMARY KEY (business, period, player))"))));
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

    public void load(Map<UUID, Business> out) throws SQLException {
        out.clear();
        for (Business b : db.select("SELECT id, name, owner, owner_name, created, hiring, turnover FROM " + businesses,
                rs -> new Business(UUID.fromString(rs.getString(1)), rs.getString(2), UUID.fromString(rs.getString(3)), rs.getString(4), rs.getLong(5), rs.getInt(6) != 0, rs.getLong(7)))) {
            out.put(b.id(), b);
        }
        for (var e : db.select("SELECT business, player, name, salary, joined FROM " + employees,
                rs -> new Object[]{rs.getString(1), new Business.Employee(UUID.fromString(rs.getString(2)), rs.getString(3), rs.getLong(4), rs.getLong(5))})) {
            Business b = out.get(UUID.fromString((String) e[0]));
            if (b != null) {
                Business.Employee emp = (Business.Employee) e[1];
                b.employees().put(emp.id(), emp);
            }
        }
    }

    public long paidIn(UUID business, long period) throws SQLException {
        return db.selectOne("SELECT COALESCE(SUM(cents), 0) FROM " + pay + " WHERE business = ? AND period = ?", rs -> rs.getLong(1), business.toString(), period).orElse(0L);
    }

    public boolean wasPaid(UUID business, long period, UUID player) throws SQLException {
        return db.selectOne("SELECT 1 FROM " + pay + " WHERE business = ? AND period = ? AND player = ?", rs -> 1, business.toString(), period, player.toString()).isPresent();
    }
}
