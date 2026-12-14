package dev.nexus.relationships;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Tables {@code rel_links} (one row per couple), {@code rel_members} (one row per partner: the primary key is what keeps a player in one
 * relationship), {@code rel_proposals} and {@code rel_perks} (how many perk payments a couple got on a day).
 */
public final class RelStore {

    public record Proposal(UUID from, String fromName, UUID to, String toName, long createdAt) {
    }

    private final DatabaseService db;
    private final String links;
    private final String members;
    private final String proposals;
    private final String perks;

    public RelStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.links = db.table("rel_links");
        this.members = db.table("rel_members");
        this.proposals = db.table("rel_proposals");
        this.perks = db.table("rel_perks");
        db.migrate("relationships", List.of(Migration.of(1, "create relationship tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + links + " (id CHAR(24) NOT NULL PRIMARY KEY, a CHAR(36) NOT NULL, a_name VARCHAR(32) NOT NULL, b CHAR(36) NOT NULL, "
                        + "b_name VARCHAR(32) NOT NULL, since BIGINT NOT NULL, home_owner CHAR(36), home_name VARCHAR(48))",
                "CREATE TABLE IF NOT EXISTS " + members + " (player CHAR(36) NOT NULL PRIMARY KEY, link CHAR(24) NOT NULL, tp_allowed INT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + proposals + " (sender CHAR(36) NOT NULL, target CHAR(36) NOT NULL, sender_name VARCHAR(32) NOT NULL, target_name VARCHAR(32) NOT NULL, "
                        + "created_at BIGINT NOT NULL, PRIMARY KEY (sender, target))",
                "CREATE INDEX " + d.table("idx_rel_proposals_target") + " ON " + proposals + " (target)",
                "CREATE TABLE IF NOT EXISTS " + perks + " (link CHAR(24) NOT NULL, day BIGINT NOT NULL, paid INT NOT NULL, PRIMARY KEY (link, day))"))));
    }

    // ---- links ----

    public CompletableFuture<Optional<Link>> linkOf(UUID player) {
        return db.queryAsync(c -> Optional.ofNullable(linkOf(c, player)));
    }

    Link linkOf(Connection c, UUID player) throws SQLException {
        try (var st = c.prepareStatement("SELECT l.id, l.a, l.a_name, l.b, l.b_name, l.since, l.home_owner, l.home_name FROM " + links + " l JOIN " + members
                + " m ON m.link = l.id WHERE m.player = ?")) {
            st.setString(1, player.toString());
            try (var rs = st.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                String ho = rs.getString(7);
                return new Link(rs.getString(1), UUID.fromString(rs.getString(2)), rs.getString(3), UUID.fromString(rs.getString(4)), rs.getString(5), rs.getLong(6),
                        ho == null ? null : UUID.fromString(ho), rs.getString(8));
            }
        }
    }

    public CompletableFuture<List<Link>> allLinks() {
        return db.selectAsync("SELECT id, a, a_name, b, b_name, since, home_owner, home_name FROM " + links + " ORDER BY since", rs -> {
            String ho = rs.getString(7);
            return new Link(rs.getString(1), UUID.fromString(rs.getString(2)), rs.getString(3), UUID.fromString(rs.getString(4)), rs.getString(5), rs.getLong(6),
                    ho == null ? null : UUID.fromString(ho), rs.getString(8));
        });
    }

    /**
     * Creates the couple. Returns null when one of the two already has a partner (the primary key of {@code rel_members} decides, so two
     * accepted proposals at the same time cannot both win). The proposals of both players are dropped.
     */
    public CompletableFuture<Link> create(UUID a, String aName, UUID b, String bName, long now) {
        return db.transactionAsync(c -> {
            if (linkOf(c, a) != null || linkOf(c, b) != null) {
                return null;
            }
            String id = UUID.randomUUID().toString().replace("-", "").substring(0, 24);
            try (var st = c.prepareStatement("INSERT INTO " + links + " (id, a, a_name, b, b_name, since) VALUES (?,?,?,?,?,?)")) {
                st.setString(1, id);
                st.setString(2, a.toString());
                st.setString(3, aName);
                st.setString(4, b.toString());
                st.setString(5, bName);
                st.setLong(6, now);
                st.executeUpdate();
            }
            for (UUID who : new UUID[]{a, b}) {
                try (var st = c.prepareStatement("INSERT INTO " + members + " (player, link, tp_allowed) VALUES (?,?,1)")) {
                    st.setString(1, who.toString());
                    st.setString(2, id);
                    st.executeUpdate();
                }
            }
            try (var st = c.prepareStatement("DELETE FROM " + proposals + " WHERE sender IN (?,?) OR target IN (?,?)")) {
                st.setString(1, a.toString());
                st.setString(2, b.toString());
                st.setString(3, a.toString());
                st.setString(4, b.toString());
                st.executeUpdate();
            }
            return new Link(id, a, aName, b, bName, now, null, null);
        });
    }

    /** Ends the couple of {@code player}; returns the removed link, or empty when there was none. */
    public CompletableFuture<Optional<Link>> remove(UUID player) {
        return db.transactionAsync(c -> {
            Link l = linkOf(c, player);
            if (l == null) {
                return Optional.<Link>empty();
            }
            try (var st = c.prepareStatement("DELETE FROM " + members + " WHERE link = ?")) {
                st.setString(1, l.id());
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("DELETE FROM " + links + " WHERE id = ?")) {
                st.setString(1, l.id());
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("DELETE FROM " + perks + " WHERE link = ?")) {
                st.setString(1, l.id());
                st.executeUpdate();
            }
            return Optional.of(l);
        });
    }

    public CompletableFuture<Integer> setHome(String linkId, UUID owner, String name) {
        return db.updateAsync("UPDATE " + links + " SET home_owner = ?, home_name = ? WHERE id = ?", owner == null ? null : owner.toString(), name, linkId);
    }

    public CompletableFuture<Boolean> tpAllowed(UUID player) {
        return db.selectOneAsync("SELECT tp_allowed FROM " + members + " WHERE player = ?", rs -> rs.getInt(1) == 1, player.toString()).thenApply(o -> o.orElse(true));
    }

    public CompletableFuture<Integer> setTpAllowed(UUID player, boolean allowed) {
        return db.updateAsync("UPDATE " + members + " SET tp_allowed = ? WHERE player = ?", allowed ? 1 : 0, player.toString());
    }

    // ---- proposals ----

    public CompletableFuture<Integer> addProposal(Proposal p) {
        return db.transactionAsync(c -> {
            try (var st = c.prepareStatement("DELETE FROM " + proposals + " WHERE sender = ? AND target = ?")) {
                st.setString(1, p.from().toString());
                st.setString(2, p.to().toString());
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + proposals + " (sender, target, sender_name, target_name, created_at) VALUES (?,?,?,?,?)")) {
                st.setString(1, p.from().toString());
                st.setString(2, p.to().toString());
                st.setString(3, p.fromName());
                st.setString(4, p.toName());
                st.setLong(5, p.createdAt());
                return st.executeUpdate();
            }
        });
    }

    public CompletableFuture<Optional<Proposal>> proposal(UUID from, UUID to, long notBefore) {
        return db.selectOneAsync("SELECT sender_name, target_name, created_at FROM " + proposals + " WHERE sender = ? AND target = ? AND created_at >= ?",
                rs -> new Proposal(from, rs.getString(1), to, rs.getString(2), rs.getLong(3)), from.toString(), to.toString(), notBefore);
    }

    public CompletableFuture<List<Proposal>> proposalsTo(UUID to, long notBefore) {
        return db.selectAsync("SELECT sender, sender_name, target_name, created_at FROM " + proposals + " WHERE target = ? AND created_at >= ? ORDER BY created_at",
                rs -> new Proposal(UUID.fromString(rs.getString(1)), rs.getString(2), to, rs.getString(3), rs.getLong(4)), to.toString(), notBefore);
    }

    public CompletableFuture<Integer> countFrom(UUID from, long notBefore) {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + proposals + " WHERE sender = ? AND created_at >= ?", rs -> rs.getInt(1), from.toString(), notBefore).thenApply(o -> o.orElse(0));
    }

    public CompletableFuture<Integer> countTo(UUID to, long notBefore) {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + proposals + " WHERE target = ? AND created_at >= ?", rs -> rs.getInt(1), to.toString(), notBefore).thenApply(o -> o.orElse(0));
    }

    public CompletableFuture<Integer> deleteProposal(UUID from, UUID to) {
        return db.updateAsync("DELETE FROM " + proposals + " WHERE sender = ? AND target = ?", from.toString(), to.toString());
    }

    public CompletableFuture<Integer> purge(long before) {
        return db.updateAsync("DELETE FROM " + proposals + " WHERE created_at < ?", before);
    }

    // ---- perks ----

    /** Counts one perk payment for the day if the cap allows it; true for the call that got it. */
    public CompletableFuture<Boolean> payPerk(String link, long day, int cap) {
        return db.transactionAsync(c -> {
            int paid = 0;
            boolean exists = false;
            try (var st = c.prepareStatement("SELECT paid FROM " + perks + " WHERE link = ? AND day = ?")) {
                st.setString(1, link);
                st.setLong(2, day);
                try (var rs = st.executeQuery()) {
                    if (rs.next()) {
                        exists = true;
                        paid = rs.getInt(1);
                    }
                }
            }
            if (paid >= cap) {
                return false;
            }
            String sql = exists ? "UPDATE " + perks + " SET paid = ? WHERE link = ? AND day = ?" : "INSERT INTO " + perks + " (paid, link, day) VALUES (?,?,?)";
            try (var st = c.prepareStatement(sql)) {
                st.setInt(1, paid + 1);
                st.setString(2, link);
                st.setLong(3, day);
                st.executeUpdate();
            }
            return true;
        });
    }
}
