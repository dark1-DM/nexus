package dev.nexus.friends;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code friends_links} (two rows per friendship), {@code friends_requests}, {@code friends_blocks}. */
public final class FriendsStore {

    private final DatabaseService db;
    private final String links;
    private final String requests;
    private final String blocks;

    public FriendsStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.links = db.table("friends_links");
        this.requests = db.table("friends_requests");
        this.blocks = db.table("friends_blocks");
        db.migrate("friends", List.of(Migration.of(1, "create friends tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + links + " (owner CHAR(36) NOT NULL, friend CHAR(36) NOT NULL, friend_name VARCHAR(32) NOT NULL, "
                        + "since BIGINT NOT NULL, PRIMARY KEY (owner, friend))",
                "CREATE TABLE IF NOT EXISTS " + requests + " (sender CHAR(36) NOT NULL, target CHAR(36) NOT NULL, sender_name VARCHAR(32) NOT NULL, "
                        + "created_at BIGINT NOT NULL, PRIMARY KEY (sender, target))",
                "CREATE INDEX " + d.table("idx_friends_requests_target") + " ON " + requests + " (target)",
                "CREATE TABLE IF NOT EXISTS " + blocks + " (owner CHAR(36) NOT NULL, blocked CHAR(36) NOT NULL, blocked_name VARCHAR(32) NOT NULL, "
                        + "created_at BIGINT NOT NULL, PRIMARY KEY (owner, blocked))")),
                new Migration(2, "import the block list of NexusMail", this::importMailBlocks)));
    }

    // ---- friends ----

    public CompletableFuture<Void> addFriendship(UUID a, String aName, UUID b, String bName, long now) {
        return db.transactionAsync(c -> {
            put(c, links, a, b, bName, now);
            put(c, links, b, a, aName, now);
            delete(c, requests, "sender", a, "target", b);
            delete(c, requests, "sender", b, "target", a);
            return (Void) null;
        });
    }

    private void put(Connection c, String table, UUID owner, UUID other, String name, long now) throws SQLException {
        String col = table.equals(links) ? "friend" : "blocked";
        String nameCol = table.equals(links) ? "friend_name" : "blocked_name";
        String when = table.equals(links) ? "since" : "created_at";
        delete(c, table, "owner", owner, col, other);
        try (var st = c.prepareStatement("INSERT INTO " + table + " (owner, " + col + ", " + nameCol + ", " + when + ") VALUES (?,?,?,?)")) {
            st.setString(1, owner.toString());
            st.setString(2, other.toString());
            st.setString(3, name);
            st.setLong(4, now);
            st.executeUpdate();
        }
    }

    private void delete(Connection c, String table, String col1, UUID v1, String col2, UUID v2) throws SQLException {
        try (var st = c.prepareStatement("DELETE FROM " + table + " WHERE " + col1 + " = ? AND " + col2 + " = ?")) {
            st.setString(1, v1.toString());
            st.setString(2, v2.toString());
            st.executeUpdate();
        }
    }

    public CompletableFuture<Integer> removeFriendship(UUID a, UUID b) {
        return db.transactionAsync(c -> {
            delete(c, links, "owner", a, "friend", b);
            delete(c, links, "owner", b, "friend", a);
            return 1;
        });
    }

    public CompletableFuture<List<Entry>> friends(UUID owner) {
        return db.selectAsync("SELECT friend, friend_name, since FROM " + links + " WHERE owner = ? ORDER BY friend_name",
                rs -> new Entry(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getLong(3)), owner.toString());
    }

    public CompletableFuture<Boolean> areFriends(UUID a, UUID b) {
        return db.selectOneAsync("SELECT 1 FROM " + links + " WHERE owner = ? AND friend = ?", rs -> 1, a.toString(), b.toString()).thenApply(o -> o.isPresent());
    }

    // ---- requests ----

    public CompletableFuture<Integer> addRequest(UUID sender, String senderName, UUID target, long now) {
        return db.transactionAsync(c -> {
            delete(c, requests, "sender", sender, "target", target);
            try (var st = c.prepareStatement("INSERT INTO " + requests + " (sender, target, sender_name, created_at) VALUES (?,?,?,?)")) {
                st.setString(1, sender.toString());
                st.setString(2, target.toString());
                st.setString(3, senderName);
                st.setLong(4, now);
                return st.executeUpdate();
            }
        });
    }

    public CompletableFuture<Boolean> hasRequest(UUID sender, UUID target) {
        return db.selectOneAsync("SELECT 1 FROM " + requests + " WHERE sender = ? AND target = ?", rs -> 1, sender.toString(), target.toString()).thenApply(o -> o.isPresent());
    }

    public CompletableFuture<List<Entry>> requestsTo(UUID target, long notBefore) {
        return db.selectAsync("SELECT sender, sender_name, created_at FROM " + requests + " WHERE target = ? AND created_at >= ? ORDER BY created_at",
                rs -> new Entry(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getLong(3)), target.toString(), notBefore);
    }

    public CompletableFuture<Integer> deleteRequest(UUID sender, UUID target) {
        return db.updateAsync("DELETE FROM " + requests + " WHERE sender = ? AND target = ?", sender.toString(), target.toString());
    }

    public CompletableFuture<Integer> purgeRequests(long before) {
        return db.updateAsync("DELETE FROM " + requests + " WHERE created_at < ?", before);
    }

    // ---- blocks ----

    /** Blocking removes the friendship and every request between the two. */
    public CompletableFuture<Void> addBlock(UUID owner, UUID other, String otherName, long now) {
        return db.transactionAsync(c -> {
            put(c, blocks, owner, other, otherName, now);
            delete(c, links, "owner", owner, "friend", other);
            delete(c, links, "owner", other, "friend", owner);
            delete(c, requests, "sender", owner, "target", other);
            delete(c, requests, "sender", other, "target", owner);
            return (Void) null;
        });
    }

    public CompletableFuture<Integer> removeBlock(UUID owner, UUID other) {
        return db.updateAsync("DELETE FROM " + blocks + " WHERE owner = ? AND blocked = ?", owner.toString(), other.toString());
    }

    public CompletableFuture<List<Entry>> blocks(UUID owner) {
        return db.selectAsync("SELECT blocked, blocked_name, created_at FROM " + blocks + " WHERE owner = ? ORDER BY blocked_name",
                rs -> new Entry(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getLong(3)), owner.toString());
    }

    public CompletableFuture<Boolean> isBlocked(UUID owner, UUID other) {
        return db.selectOneAsync("SELECT 1 FROM " + blocks + " WHERE owner = ? AND blocked = ?", rs -> 1, owner.toString(), other.toString()).thenApply(o -> o.isPresent());
    }

    /** Copies the rows of NexusMail's old {@code mail_blocks} table (the same SQL runs once as migration 2 and on demand). */
    public CompletableFuture<Integer> importMailBlocks() {
        return db.transactionAsync(this::importMailBlocks);
    }

    private int importMailBlocks(Connection c) throws SQLException {
        String mailBlocks = db.table("mail_blocks");
        boolean exists;
        try (var rs = c.getMetaData().getTables(null, null, mailBlocks, null)) {
            exists = rs.next();
        }
        if (!exists) {
            return 0;
        }
        int n = 0;
        var rows = new java.util.ArrayList<String[]>();
        try (var st = c.prepareStatement("SELECT owner, blocked, blocked_name FROM " + mailBlocks); var rs = st.executeQuery()) {
            while (rs.next()) {
                rows.add(new String[]{rs.getString(1), rs.getString(2), rs.getString(3)});
            }
        }
        for (String[] r : rows) {
            boolean present;
            try (var q = c.prepareStatement("SELECT 1 FROM " + blocks + " WHERE owner = ? AND blocked = ?")) {
                q.setString(1, r[0]);
                q.setString(2, r[1]);
                try (var qr = q.executeQuery()) {
                    present = qr.next();
                }
            }
            if (!present) {
                try (var ins = c.prepareStatement("INSERT INTO " + blocks + " (owner, blocked, blocked_name, created_at) VALUES (?,?,?,?)")) {
                    ins.setString(1, r[0]);
                    ins.setString(2, r[1]);
                    ins.setString(3, r[2]);
                    ins.setLong(4, System.currentTimeMillis());
                    ins.executeUpdate();
                    n++;
                }
            }
        }
        return n;
    }
}
