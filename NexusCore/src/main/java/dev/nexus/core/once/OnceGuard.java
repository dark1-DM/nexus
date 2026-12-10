package dev.nexus.core.once;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;

/**
 * Exactly-once guard backed by the shared database. {@link #claim} succeeds for the first caller (on any server
 * using the same database) and fails for every later one, so a reward, payout or event run cannot be given twice.
 * Claims are permanent until {@link #release} is called. Methods block on the database: call them off the main thread.
 *
 * @since API 10
 */
public final class OnceGuard {

    private final DatabaseService db;
    private final String table;

    public OnceGuard(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("once_guard");
        db.migrate("core-once", List.of(Migration.of(1, "once guard", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "scope VARCHAR(64) NOT NULL, "
                        + "claim_key VARCHAR(190) NOT NULL, "
                        + "claimed_at BIGINT NOT NULL, "
                        + "owner VARCHAR(64) NOT NULL, "
                        + "PRIMARY KEY (scope, claim_key))"))));
    }

    /** Tries to claim {@code scope/key}; true only for the first caller ever. */
    public boolean claim(String scope, String key, String owner) throws SQLException {
        check(scope, key);
        return db.transaction(c -> {
            try (var st = c.prepareStatement("SELECT 1 FROM " + table + " WHERE scope = ? AND claim_key = ?")) {
                st.setString(1, scope);
                st.setString(2, key);
                try (var rs = st.executeQuery()) {
                    if (rs.next()) {
                        return false;
                    }
                }
            }
            try (var st = c.prepareStatement("INSERT INTO " + table + " (scope, claim_key, claimed_at, owner) VALUES (?, ?, ?, ?)")) {
                st.setString(1, scope);
                st.setString(2, key);
                st.setLong(3, System.currentTimeMillis());
                st.setString(4, owner == null ? "" : owner);
                st.executeUpdate();
                return true;
            } catch (SQLException e) {
                if (isDuplicate(e)) {
                    return false;
                }
                throw e;
            }
        });
    }

    public boolean isClaimed(String scope, String key) throws SQLException {
        check(scope, key);
        return db.selectOne("SELECT 1 FROM " + table + " WHERE scope = ? AND claim_key = ?", rs -> 1, scope, key).isPresent();
    }

    /** Removes a claim (e.g. after a failed delivery). Returns whether one existed. */
    public boolean release(String scope, String key) throws SQLException {
        check(scope, key);
        return db.update("DELETE FROM " + table + " WHERE scope = ? AND claim_key = ?", scope, key) > 0;
    }

    /** Deletes every claim of a scope (e.g. a finished season). Returns the number removed. */
    public int clearScope(String scope) throws SQLException {
        check(scope, "-");
        return db.update("DELETE FROM " + table + " WHERE scope = ?", scope);
    }

    private static boolean isDuplicate(SQLException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException s && ("23000".equals(s.getSQLState()) || "23505".equals(s.getSQLState())
                    || s.getErrorCode() == 1062 || s.getErrorCode() == 19 || s.getErrorCode() == 2067)) {
                return true;
            }
        }
        return false;
    }

    private static void check(String scope, String key) {
        if (scope == null || scope.isBlank() || scope.length() > 64) {
            throw new IllegalArgumentException("scope must be 1 to 64 characters");
        }
        if (key == null || key.isBlank() || key.length() > 190) {
            throw new IllegalArgumentException("key must be 1 to 190 characters");
        }
    }
}
