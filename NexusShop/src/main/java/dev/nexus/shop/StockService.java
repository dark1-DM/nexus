package dev.nexus.shop;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Stock and per-player limits of shop items. The server's stock is kept in memory (loaded at start-up) and
 * every change is written to the database in the background; per-player counts are loaded when a player joins.
 * Periods are fixed windows ({@code restock} long) counted from midnight in the server's time zone, so a
 * {@code 1d} restock happens every night at 00:00. Call on the main thread.
 */
public final class StockService implements Listener {

    private static final int NO_LIMIT = Integer.MAX_VALUE;

    private record Stock(int remaining, long period) {
    }

    /** Units a player bought and sold in one period. */
    private record Counts(int bought, int sold, long period) {
    }

    private final Plugin plugin;
    private final DatabaseService db;
    private final String stockTable;
    private final String limitTable;
    private final Map<String, Stock> stock = new HashMap<>();
    private final Map<UUID, Map<String, Counts>> players = new ConcurrentHashMap<>();

    public StockService(Plugin plugin, DatabaseService db) throws SQLException {
        this.plugin = plugin;
        this.db = db;
        this.stockTable = db.table("shop_stock");
        this.limitTable = db.table("shop_limits");
        db.migrate("shop-stock", List.of(Migration.of(1, "create shop stock and player limits", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + stockTable + " ("
                        + "item_key VARCHAR(140) NOT NULL PRIMARY KEY, "
                        + "remaining INT NOT NULL, "
                        + "period BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + limitTable + " ("
                        + "player CHAR(36) NOT NULL, "
                        + "item_key VARCHAR(140) NOT NULL, "
                        + "bought INT NOT NULL, "
                        + "sold INT NOT NULL, "
                        + "period BIGINT NOT NULL, "
                        + "PRIMARY KEY (player, item_key))"))));
        db.select("SELECT item_key, remaining, period FROM " + stockTable, rs -> {
            stock.put(rs.getString("item_key"), new Stock(rs.getInt("remaining"), rs.getLong("period")));
            return null;
        });
        plugin.getServer().getOnlinePlayers().forEach(p -> load(p.getUniqueId()));
    }

    public static String key(ShopItem item) {
        return item.categoryId() + ":" + item.id();
    }

    // ---- periods ----

    static long period(StockRule rule, long now) {
        if (rule.restockMillis() <= 0) {
            return 0;
        }
        long offset = ZoneId.systemDefault().getRules().getOffset(java.time.Instant.ofEpochMilli(now)).getTotalSeconds() * 1000L;
        return Math.floorDiv(now + offset, rule.restockMillis());
    }

    /** Milliseconds until the next restock, or -1 if the item never restocks by itself. */
    public long untilRestock(ShopItem item, long now) {
        StockRule rule = item.stock();
        if (rule == null || rule.restockMillis() <= 0) {
            return -1;
        }
        long offset = ZoneId.systemDefault().getRules().getOffset(java.time.Instant.ofEpochMilli(now)).getTotalSeconds() * 1000L;
        long next = (period(rule, now) + 1) * rule.restockMillis() - offset;
        return Math.max(0, next - now);
    }

    // ---- queries ----

    /** Units left in the server's stock (Integer.MAX_VALUE without a stock limit). */
    public int remaining(ShopItem item) {
        StockRule rule = item.stock();
        if (rule == null || !rule.limitsStock()) {
            return NO_LIMIT;
        }
        return current(item, rule, System.currentTimeMillis()).remaining();
    }

    private Stock current(ShopItem item, StockRule rule, long now) {
        long period = period(rule, now);
        Stock s = stock.get(key(item));
        if (s == null || (rule.restockMillis() > 0 && s.period() != period)) {
            return new Stock(rule.amount(), period);
        }
        return new Stock(Math.min(s.remaining(), rule.amount()), s.period());
    }

    /** True when the player's counts are loaded (always true for items without per-player limits). */
    public boolean ready(Player player, ShopItem item) {
        StockRule rule = item.stock();
        return rule == null || !rule.limitsPlayers() || players.containsKey(player.getUniqueId());
    }

    private Counts counts(UUID player, ShopItem item, long now) {
        Map<String, Counts> map = players.get(player);
        Counts c = map == null ? null : map.get(key(item));
        long period = period(item.stock(), now);
        return c == null || c.period() != period ? new Counts(0, 0, period) : c;
    }

    /** Units this player may still buy right now (stock and personal limit), Integer.MAX_VALUE without limits. */
    public int buyable(Player player, ShopItem item) {
        StockRule rule = item.stock();
        if (rule == null) {
            return NO_LIMIT;
        }
        int left = remaining(item);
        if (rule.perPlayerBuy() >= 0) {
            left = Math.min(left, Math.max(0, rule.perPlayerBuy()
                    - counts(player.getUniqueId(), item, System.currentTimeMillis()).bought()));
        }
        return left;
    }

    /** Units this player may still buy under their personal limit only. */
    public int personalBuyLeft(Player player, ShopItem item) {
        StockRule rule = item.stock();
        if (rule == null || rule.perPlayerBuy() < 0) {
            return NO_LIMIT;
        }
        return Math.max(0, rule.perPlayerBuy() - counts(player.getUniqueId(), item, System.currentTimeMillis()).bought());
    }

    /** Units this player may still sell right now. */
    public int sellable(Player player, ShopItem item) {
        StockRule rule = item.stock();
        if (rule == null || rule.perPlayerSell() < 0) {
            return NO_LIMIT;
        }
        return Math.max(0, rule.perPlayerSell() - counts(player.getUniqueId(), item, System.currentTimeMillis()).sold());
    }

    // ---- changes ----

    public void recordBuy(Player player, ShopItem item, int units) {
        StockRule rule = item.stock();
        if (rule == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (rule.limitsStock()) {
            Stock s = current(item, rule, now);
            setStock(item, new Stock(Math.max(0, s.remaining() - units), s.period()));
        }
        if (rule.perPlayerBuy() >= 0) {
            Counts c = counts(player.getUniqueId(), item, now);
            setCounts(player.getUniqueId(), item, new Counts(c.bought() + units, c.sold(), c.period()));
        }
    }

    public void recordSell(Player player, ShopItem item, int units) {
        StockRule rule = item.stock();
        if (rule == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (rule.limitsStock() && rule.sellAddsStock()) {
            Stock s = current(item, rule, now);
            setStock(item, new Stock(Math.min(rule.amount(), s.remaining() + units), s.period()));
        }
        if (rule.perPlayerSell() >= 0) {
            Counts c = counts(player.getUniqueId(), item, now);
            setCounts(player.getUniqueId(), item, new Counts(c.bought(), c.sold() + units, c.period()));
        }
    }

    /** Refills an item's stock to its full amount (staff). False when the item has no stock limit. */
    public boolean restock(ShopItem item) {
        StockRule rule = item.stock();
        if (rule == null || !rule.limitsStock()) {
            return false;
        }
        setStock(item, new Stock(rule.amount(), period(rule, System.currentTimeMillis())));
        return true;
    }

    private void setStock(ShopItem item, Stock s) {
        String key = key(item);
        stock.put(key, s);
        db.updateAsync(db.type().upsert(stockTable, List.of("item_key"), List.of("item_key", "remaining", "period")),
                key, s.remaining(), s.period()).whenComplete((n, e) -> {
                    if (e != null) {
                        plugin.getLogger().log(Level.WARNING, "Could not save shop stock of " + key, e);
                    }
                });
    }

    private void setCounts(UUID player, ShopItem item, Counts c) {
        String key = key(item);
        players.computeIfAbsent(player, k -> new ConcurrentHashMap<>()).put(key, c);
        db.forPlayer(player).updateAsync(db.type().upsert(limitTable, List.of("player", "item_key"),
                        List.of("player", "item_key", "bought", "sold", "period")),
                player, key, c.bought(), c.sold(), c.period()).whenComplete((n, e) -> {
                    if (e != null) {
                        plugin.getLogger().log(Level.WARNING, "Could not save shop limits of " + player, e);
                    }
                });
    }

    // ---- player data ----

    private void load(UUID player) {
        db.forPlayer(player).selectAsync("SELECT item_key, bought, sold, period FROM " + limitTable + " WHERE player = ?",
                rs -> Map.entry(rs.getString("item_key"), new Counts(rs.getInt("bought"), rs.getInt("sold"),
                        rs.getLong("period"))), player).whenComplete((rows, error) -> {
                    if (error != null) {
                        plugin.getLogger().log(Level.WARNING, "Could not load shop limits of " + player, error);
                        return;
                    }
                    if (!plugin.isEnabled()) {
                        return;
                    }
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        if (plugin.getServer().getPlayer(player) == null) {
                            return;
                        }
                        Map<String, Counts> map = new ConcurrentHashMap<>();
                        rows.forEach(e -> map.put(e.getKey(), e.getValue()));
                        players.put(player, map);
                    });
                });
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        load(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        players.remove(event.getPlayer().getUniqueId());
    }
}
