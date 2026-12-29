package dev.nexus.store;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Purchases in the database. How often each player bought each product is read when they join and kept in memory,
 * so a limit can be checked on the main thread; every purchase is written in the background. The rows are what limits
 * are counted from, so they are written even with the purchase log off: such a row is marked as not logged, carries no
 * name or price and never appears in the history.
 */
public final class PurchaseStore {

    /** One row of the purchase log. */
    public record Purchase(UUID player, String product, String name, double price, long time) {
    }

    private final DatabaseService db;
    private final String table;
    private final Map<UUID, Map<String, Integer>> counts = new ConcurrentHashMap<>();

    public PurchaseStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("store_purchases");
        db.migrate("store", List.of(Migration.of(1, "create store purchases", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "id " + d.type().autoIncrementPrimaryKey() + ", "
                        + "player CHAR(36) NOT NULL, "
                        + "product VARCHAR(140) NOT NULL, "
                        + "name VARCHAR(200) NOT NULL, "
                        + "price DOUBLE NOT NULL, "
                        + "created_at BIGINT NOT NULL)",
                "CREATE INDEX idx_" + table + "_player ON " + table + " (player)")),
                Migration.of(2, "count purchases without logging them", db, d -> List.of(
                        "ALTER TABLE " + table + " ADD COLUMN logged INT NOT NULL DEFAULT 1"))));
    }

    /** Reads the purchase counts of a player in the background. */
    public CompletableFuture<Void> load(UUID player) {
        return db.selectAsync("SELECT product, COUNT(*) AS n FROM " + table + " WHERE player = ? GROUP BY product",
                rs -> Map.entry(rs.getString("product"), rs.getInt("n")), player.toString()).thenAccept(rows -> {
            Map<String, Integer> map = new HashMap<>();
            rows.forEach(e -> map.merge(e.getKey(), e.getValue(), Integer::sum));
            counts.merge(player, map, (live, loaded) -> {
                // Purchases made while the read was running are already in `live`.
                loaded.forEach((k, v) -> live.merge(k, v, Math::max));
                return live;
            });
        });
    }

    public void forget(UUID player) {
        counts.remove(player);
    }

    public boolean loaded(UUID player) {
        return counts.containsKey(player);
    }

    public int bought(UUID player, String productKey) {
        Map<String, Integer> map = counts.get(player);
        return map == null ? 0 : map.getOrDefault(productKey, 0);
    }

    /** Counts a purchase now and writes it in the background. */
    public void record(UUID player, Product product, double price, boolean log) {
        counts.computeIfAbsent(player, k -> new ConcurrentHashMap<>()).merge(product.key(), 1, Integer::sum);
        db.updateAsync("INSERT INTO " + table + " (player, product, name, price, created_at, logged) VALUES (?, ?, ?, ?, ?, ?)",
                player.toString(), product.key(), log ? product.name() : "", log ? price : 0, System.currentTimeMillis(),
                log ? 1 : 0);
    }

    /** The latest purchases, newest first, of one player or (null) of everyone. */
    public CompletableFuture<List<Purchase>> recent(UUID player, int limit) {
        String where = " WHERE logged = 1" + (player == null ? "" : " AND player = ?");
        Object[] params = player == null ? new Object[0] : new Object[]{player.toString()};
        return db.selectAsync("SELECT player, product, name, price, created_at FROM " + table + where
                + " ORDER BY id DESC LIMIT " + Math.max(1, Math.min(200, limit)), rs -> new Purchase(
                UUID.fromString(rs.getString("player")), rs.getString("product"), rs.getString("name"),
                rs.getDouble("price"), rs.getLong("created_at")), params);
    }
}
