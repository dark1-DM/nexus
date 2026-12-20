package dev.nexus.alliances;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;

/** Tables {@code al_links} (one row per pair that is not neutral) and {@code al_requests}. Keys are "kind:id". */
public final class AllianceStore {

    public record Link(String a, String b, Relation relation, long since, long until) {
    }

    public record Request(String from, String to, String type, long created) {
    }

    private final DatabaseService db;
    private final String links;
    private final String requests;

    public AllianceStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.links = db.table("al_links");
        this.requests = db.table("al_requests");
        db.migrate("alliances", List.of(Migration.of(1, "create alliance tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + links + " (org_a VARCHAR(80) NOT NULL, org_b VARCHAR(80) NOT NULL, relation VARCHAR(10) NOT NULL, "
                        + "since BIGINT NOT NULL, until_at BIGINT NOT NULL, PRIMARY KEY (org_a, org_b))",
                "CREATE TABLE IF NOT EXISTS " + requests + " (org_from VARCHAR(80) NOT NULL, org_to VARCHAR(80) NOT NULL, type VARCHAR(10) NOT NULL, "
                        + "created BIGINT NOT NULL, PRIMARY KEY (org_from, org_to, type))"))));
    }

    public List<Link> links() throws SQLException {
        return db.select("SELECT org_a, org_b, relation, since, until_at FROM " + links,
                rs -> new Link(rs.getString(1), rs.getString(2), Relation.valueOf(rs.getString(3)), rs.getLong(4), rs.getLong(5)));
    }

    public List<Request> requests() throws SQLException {
        return db.select("SELECT org_from, org_to, type, created FROM " + requests,
                rs -> new Request(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4)));
    }

    /** Stores a relation; NEUTRAL removes the row. Delete and insert happen in one transaction, so order cannot break. */
    public void saveLink(Link l) {
        db.transactionAsync(c -> {
            exec(c, "DELETE FROM " + links + " WHERE org_a = ? AND org_b = ?", l.a(), l.b());
            if (l.relation() != Relation.NEUTRAL) {
                exec(c, "INSERT INTO " + links + " (org_a, org_b, relation, since, until_at) VALUES (?, ?, ?, ?, ?)",
                        l.a(), l.b(), l.relation().name(), l.since(), l.until());
            }
            return null;
        });
    }

    public void saveRequest(Request r) {
        db.transactionAsync(c -> {
            exec(c, "DELETE FROM " + requests + " WHERE org_from = ? AND org_to = ? AND type = ?", r.from(), r.to(), r.type());
            exec(c, "INSERT INTO " + requests + " (org_from, org_to, type, created) VALUES (?, ?, ?, ?)", r.from(), r.to(), r.type(), r.created());
            return null;
        });
    }

    private static void exec(java.sql.Connection c, String sql, Object... params) throws SQLException {
        try (var st = c.prepareStatement(sql)) {
            for (int i = 0; i < params.length; i++) {
                st.setObject(i + 1, params[i]);
            }
            st.executeUpdate();
        }
    }

    public void deleteRequest(String from, String to, String type) {
        db.updateAsync("DELETE FROM " + requests + " WHERE org_from = ? AND org_to = ? AND type = ?", from, to, type);
    }

    public void forget(String key) {
        db.transactionAsync(c -> {
            exec(c, "DELETE FROM " + links + " WHERE org_a = ? OR org_b = ?", key, key);
            exec(c, "DELETE FROM " + requests + " WHERE org_from = ? OR org_to = ?", key, key);
            return null;
        });
    }
}
