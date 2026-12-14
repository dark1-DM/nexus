package dev.nexus.talents;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code talents_points} (a balance per player and pool) and {@code talents_nodes} (rank and the points spent on it, so a respec refunds what was paid). */
public final class TalentStore {

    private final DatabaseService db;
    private final String points;
    private final String nodes;
    private final String uses;

    public TalentStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.points = db.table("talents_points");
        this.nodes = db.table("talents_nodes");
        this.uses = db.table("talents_respecs");
        db.migrate("talents", List.of(Migration.of(1, "create talent tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + points + " (player CHAR(36) NOT NULL, pool VARCHAR(32) NOT NULL, points INT NOT NULL, PRIMARY KEY (player, pool))",
                "CREATE TABLE IF NOT EXISTS " + nodes + " (player CHAR(36) NOT NULL, tree VARCHAR(32) NOT NULL, node VARCHAR(32) NOT NULL, rank INT NOT NULL, spent INT NOT NULL, PRIMARY KEY (player, tree, node))",
                "CREATE TABLE IF NOT EXISTS " + uses + " (player CHAR(36) NOT NULL PRIMARY KEY, used INT NOT NULL)"))));
    }

    public CompletableFuture<Map<String, Integer>> pointsOf(UUID player) {
        return db.selectAsync("SELECT pool, points FROM " + points + " WHERE player = ?", rs -> new Object[]{rs.getString(1), rs.getInt(2)}, player.toString()).thenApply(list -> {
            Map<String, Integer> m = new HashMap<>();
            list.forEach(o -> m.put((String) o[0], (Integer) o[1]));
            return m;
        });
    }

    public record Rank(int rank, int spent) {
    }

    public CompletableFuture<Map<String, Rank>> ranksOf(UUID player) {
        return db.selectAsync("SELECT tree, node, rank, spent FROM " + nodes + " WHERE player = ?", rs -> new Object[]{rs.getString(1) + "/" + rs.getString(2), new Rank(rs.getInt(3), rs.getInt(4))}, player.toString()).thenApply(list -> {
            Map<String, Rank> m = new HashMap<>();
            list.forEach(o -> m.put((String) o[0], (Rank) o[1]));
            return m;
        });
    }

    /** Adds {@code amount} (may be negative; the balance stops at zero) and returns the new balance. */
    public CompletableFuture<Integer> grant(UUID player, String pool, int amount) {
        return db.transactionAsync(c -> {
            int now = balance(c, player, pool);
            int next = Math.max(0, now + amount);
            put(c, player, pool, next);
            return next;
        });
    }

    int balance(Connection c, UUID player, String pool) throws SQLException {
        try (var st = c.prepareStatement("SELECT points FROM " + points + " WHERE player = ? AND pool = ?")) {
            st.setString(1, player.toString());
            st.setString(2, pool);
            try (var rs = st.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    private void put(Connection c, UUID player, String pool, int value) throws SQLException {
        try (var st = c.prepareStatement("DELETE FROM " + points + " WHERE player = ? AND pool = ?")) {
            st.setString(1, player.toString());
            st.setString(2, pool);
            st.executeUpdate();
        }
        try (var st = c.prepareStatement("INSERT INTO " + points + " (player, pool, points) VALUES (?,?,?)")) {
            st.setString(1, player.toString());
            st.setString(2, pool);
            st.setInt(3, value);
            st.executeUpdate();
        }
    }

    public enum Spend { OK, NO_POINTS, MAXED, LOCKED }

    public record SpendResult(Spend result, int rank, int balance) {
    }

    /**
     * Buys one rank of a node. In ONE transaction: the balance is read and reduced, the prerequisites are read, the rank goes up. Nothing
     * that is read here can change in between because all of it is inside the transaction, and the per-player gate of the service keeps two
     * clicks from running at once.
     */
    public CompletableFuture<SpendResult> spend(UUID player, Tree tree, Tree.Node node) {
        return db.transactionAsync(c -> {
            Map<String, Integer> have = ranks(c, player, tree.id());
            int rank = have.getOrDefault(node.id(), 0);
            if (rank >= node.maxRank()) {
                return new SpendResult(Spend.MAXED, rank, balance(c, player, tree.pool()));
            }
            for (Tree.Req r : node.requires()) {
                if (have.getOrDefault(r.node(), 0) < r.rank()) {
                    return new SpendResult(Spend.LOCKED, rank, balance(c, player, tree.pool()));
                }
            }
            int bal = balance(c, player, tree.pool());
            if (bal < node.cost()) {
                return new SpendResult(Spend.NO_POINTS, rank, bal);
            }
            put(c, player, tree.pool(), bal - node.cost());
            int spent = spentOn(c, player, tree.id(), node.id());
            try (var st = c.prepareStatement("DELETE FROM " + nodes + " WHERE player = ? AND tree = ? AND node = ?")) {
                st.setString(1, player.toString());
                st.setString(2, tree.id());
                st.setString(3, node.id());
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + nodes + " (player, tree, node, rank, spent) VALUES (?,?,?,?,?)")) {
                st.setString(1, player.toString());
                st.setString(2, tree.id());
                st.setString(3, node.id());
                st.setInt(4, rank + 1);
                st.setInt(5, spent + node.cost());
                st.executeUpdate();
            }
            return new SpendResult(Spend.OK, rank + 1, bal - node.cost());
        });
    }

    private Map<String, Integer> ranks(Connection c, UUID player, String tree) throws SQLException {
        Map<String, Integer> m = new HashMap<>();
        try (var st = c.prepareStatement("SELECT node, rank FROM " + nodes + " WHERE player = ? AND tree = ?")) {
            st.setString(1, player.toString());
            st.setString(2, tree);
            try (var rs = st.executeQuery()) {
                while (rs.next()) {
                    m.put(rs.getString(1), rs.getInt(2));
                }
            }
        }
        return m;
    }

    private int spentOn(Connection c, UUID player, String tree, String node) throws SQLException {
        try (var st = c.prepareStatement("SELECT spent FROM " + nodes + " WHERE player = ? AND tree = ? AND node = ?")) {
            st.setString(1, player.toString());
            st.setString(2, tree);
            st.setString(3, node);
            try (var rs = st.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public record Refund(String pool, int points, List<String> nodes) {
    }

    /**
     * Deletes every rank of the given trees and puts the points spent on them back, in one transaction. The rows that were deleted decide
     * the refund, so running it twice gives nothing the second time.
     */
    public CompletableFuture<List<Refund>> reset(UUID player, Map<String, String> poolOfTree) {
        return db.transactionAsync(c -> {
            Map<String, Refund> perPool = new HashMap<>();
            for (var e : poolOfTree.entrySet()) {
                int total = 0;
                List<String> removed = new ArrayList<>();
                try (var st = c.prepareStatement("SELECT node, spent FROM " + nodes + " WHERE player = ? AND tree = ?")) {
                    st.setString(1, player.toString());
                    st.setString(2, e.getKey());
                    try (var rs = st.executeQuery()) {
                        while (rs.next()) {
                            removed.add(rs.getString(1));
                            total += rs.getInt(2);
                        }
                    }
                }
                if (removed.isEmpty()) {
                    continue;
                }
                try (var st = c.prepareStatement("DELETE FROM " + nodes + " WHERE player = ? AND tree = ?")) {
                    st.setString(1, player.toString());
                    st.setString(2, e.getKey());
                    st.executeUpdate();
                }
                put(c, player, e.getValue(), balance(c, player, e.getValue()) + total);
                Refund old = perPool.get(e.getValue());
                if (old != null) {
                    removed.addAll(old.nodes());
                    total += old.points();
                }
                perPool.put(e.getValue(), new Refund(e.getValue(), total, removed));
            }
            return new ArrayList<>(perPool.values());
        });
    }

    public CompletableFuture<Integer> respecsUsed(UUID player) {
        return db.selectOneAsync("SELECT used FROM " + uses + " WHERE player = ?", rs -> rs.getInt(1), player.toString()).thenApply(o -> o.orElse(0));
    }

    public CompletableFuture<Void> countRespec(UUID player) {
        return db.transactionAsync(c -> {
            int used = 0;
            try (var st = c.prepareStatement("SELECT used FROM " + uses + " WHERE player = ?")) {
                st.setString(1, player.toString());
                try (var rs = st.executeQuery()) {
                    used = rs.next() ? rs.getInt(1) : 0;
                }
            }
            try (var st = c.prepareStatement("DELETE FROM " + uses + " WHERE player = ?")) {
                st.setString(1, player.toString());
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + uses + " (player, used) VALUES (?,?)")) {
                st.setString(1, player.toString());
                st.setInt(2, used + 1);
                st.executeUpdate();
            }
            return (Void) null;
        });
    }
}
