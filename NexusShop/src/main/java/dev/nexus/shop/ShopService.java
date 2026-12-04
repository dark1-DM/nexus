package dev.nexus.shop;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import dev.nexus.core.economy.EconomyResult;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.InventoryUtil;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Buying and selling. Runs on the main thread; the transaction log is written asynchronously. */
public final class ShopService {

    private final NexusAPI nexus;
    private final DatabaseService db;
    private final String logTable;
    private volatile ShopCatalog catalog;
    private volatile MessageBundle messages;
    private volatile boolean logTransactions;
    private StockService stock;
    private PriceService prices;

    public ShopService(NexusAPI nexus, ShopCatalog catalog, MessageBundle messages, boolean logTransactions) throws SQLException {
        this.nexus = nexus;
        this.db = nexus.database();
        this.catalog = catalog;
        this.messages = messages;
        this.logTransactions = logTransactions;
        this.logTable = db.table("shop_log");
        db.migrate("shop", List.of(Migration.of(1, "create shop log", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + logTable + " ("
                        + "id " + d.type().autoIncrementPrimaryKey() + ", "
                        + "player CHAR(36) NOT NULL, "
                        + "category VARCHAR(64) NOT NULL, "
                        + "item VARCHAR(64) NOT NULL, "
                        + "action VARCHAR(8) NOT NULL, "
                        + "amount INT NOT NULL, "
                        + "money DOUBLE NOT NULL, "
                        + "created_at BIGINT NOT NULL)"))));
    }

    public void update(ShopCatalog catalog, MessageBundle messages, boolean logTransactions) {
        this.catalog = catalog;
        this.messages = messages;
        this.logTransactions = logTransactions;
    }

    public ShopCatalog catalog() {
        return catalog;
    }

    /** Stock and limits; without one every item is unlimited. */
    public void stock(StockService stock) {
        this.stock = stock;
    }

    public StockService stock() {
        return stock;
    }

    /** Dynamic pricing; without one the shop.yml prices are used. */
    public void prices(PriceService prices) {
        this.prices = prices;
    }

    public PriceService prices() {
        return prices;
    }

    /** Price of one unit right now (dynamic pricing applied). */
    public double buyPrice(ShopItem item) {
        return prices == null ? item.buyPrice() : prices.buyPrice(item);
    }

    /** Money for one unit right now (dynamic pricing applied). */
    public double sellPrice(ShopItem item) {
        return prices == null ? item.sellPrice() : prices.sellPrice(item);
    }

    public boolean canAccess(Player player, ShopCategory category) {
        return category.permission() == null || player.hasPermission(category.permission());
    }

    public boolean canAccess(Player player, ShopItem item) {
        if (item.permission() != null && !player.hasPermission(item.permission())) {
            return false;
        }
        return catalog.category(item.categoryId()).map(c -> canAccess(player, c)).orElse(false);
    }

    /** Units of this item the player could carry right now (for the quantity menu's maximum). */
    public int maxBuyUnits(Player player, ShopItem item) {
        return InventoryUtil.space(player.getInventory(), item.item()) / item.unit();
    }

    public int ownedUnits(Player player, ShopItem item) {
        return InventoryUtil.count(player.getInventory(), item.item()) / item.unit();
    }

    public Transaction buy(Player player, ShopItem item, int units) {
        if (!item.canBuy()) {
            return Transaction.fail(ShopResult.CANNOT_BUY, item);
        }
        if (!canAccess(player, item) || !nexus.permissions().has(player, "nexusshop.buy")) {
            return Transaction.fail(ShopResult.NO_PERMISSION, item);
        }
        if (units <= 0 || units > 10_000) {
            return Transaction.fail(ShopResult.INVALID_AMOUNT, item);
        }
        if (!nexus.economy().isAvailable()) {
            return Transaction.fail(ShopResult.ECONOMY_UNAVAILABLE, item);
        }
        if (stock != null && item.stock() != null) {
            if (!stock.ready(player, item)) {
                return Transaction.fail(ShopResult.LIMITS_LOADING, item);
            }
            int left = stock.buyable(player, item);
            if (left < units) {
                ShopResult why = stock.personalBuyLeft(player, item) < units ? ShopResult.BUY_LIMIT
                        : left == 0 ? ShopResult.OUT_OF_STOCK : ShopResult.STOCK_TOO_LOW;
                return Transaction.fail(why, item);
            }
        }
        int count = units * item.unit();
        PlayerInventory inv = player.getInventory();
        if (!InventoryUtil.fits(inv, item.item(), count)) {
            return Transaction.fail(ShopResult.INVENTORY_FULL, item);
        }
        double total = round(units * buyPrice(item));
        if (total > 0) {
            EconomyResult paid = nexus.economy().withdraw(player, total);
            if (!paid.success()) {
                return new Transaction(ShopResult.NOT_ENOUGH_MONEY, item, units, count, total);
            }
        }
        int left = InventoryUtil.give(inv, item.item(), count);
        if (left > 0) {
            // Space was checked above; drop anything left over rather than losing it.
            ItemStack drop = item.item();
            for (int i = 0; i < left; i += drop.getMaxStackSize()) {
                player.getWorld().dropItemNaturally(player.getLocation(),
                        drop.asQuantity(Math.min(drop.getMaxStackSize(), left - i)));
            }
        }
        if (stock != null) {
            stock.recordBuy(player, item, units);
        }
        if (prices != null) {
            prices.record(item, units);
        }
        log(player, item, "BUY", count, total);
        return new Transaction(ShopResult.BOUGHT, item, units, count, total);
    }

    public Transaction sell(Player player, ShopItem item, int units) {
        if (!item.canSell()) {
            return Transaction.fail(ShopResult.CANNOT_SELL, item);
        }
        if (!canAccess(player, item) || !nexus.permissions().has(player, "nexusshop.sell")) {
            return Transaction.fail(ShopResult.NO_PERMISSION, item);
        }
        if (units <= 0) {
            return Transaction.fail(ShopResult.INVALID_AMOUNT, item);
        }
        if (!nexus.economy().isAvailable()) {
            return Transaction.fail(ShopResult.ECONOMY_UNAVAILABLE, item);
        }
        if (stock != null && item.stock() != null) {
            if (!stock.ready(player, item)) {
                return Transaction.fail(ShopResult.LIMITS_LOADING, item);
            }
            if (stock.sellable(player, item) < units) {
                return Transaction.fail(ShopResult.SELL_LIMIT, item);
            }
        }
        int count = units * item.unit();
        if (!InventoryUtil.remove(player.getInventory(), item.item(), count)) {
            return Transaction.fail(ShopResult.NOT_ENOUGH_ITEMS, item);
        }
        double total = round(units * sellPrice(item));
        if (total > 0) {
            EconomyResult paid = nexus.economy().deposit(player, total);
            if (!paid.success()) {
                // Give the items back when the payment fails.
                InventoryUtil.give(player.getInventory(), item.item(), count);
                return Transaction.fail(ShopResult.ECONOMY_UNAVAILABLE, item);
            }
        }
        if (stock != null) {
            stock.recordSell(player, item, units);
        }
        if (prices != null) {
            prices.record(item, -units);
        }
        log(player, item, "SELL", count, total);
        return new Transaction(ShopResult.SOLD, item, units, count, total);
    }

    /** Sells everything sellable in the player's inventory (in whole units). */
    public List<Transaction> sellAll(Player player) {
        Map<ShopItem, Integer> units = previewSellAll(player);
        List<Transaction> out = new ArrayList<>();
        for (Map.Entry<ShopItem, Integer> e : units.entrySet()) {
            Transaction t = sell(player, e.getKey(), e.getValue());
            if (t.result().success()) {
                out.add(t);
            }
        }
        return out;
    }

    /** What {@link #sellAll} would sell: shop item -> units. */
    public Map<ShopItem, Integer> previewSellAll(Player player) {
        Map<ShopItem, Integer> counts = new LinkedHashMap<>();
        for (ItemStack stack : player.getInventory().getStorageContents()) {
            if (stack == null || stack.getType().isAir()) {
                continue;
            }
            catalog.sellableFor(stack).filter(i -> canAccess(player, i))
                    .ifPresent(i -> counts.merge(i, stack.getAmount(), Integer::sum));
        }
        Map<ShopItem, Integer> units = new LinkedHashMap<>();
        counts.forEach((item, count) -> {
            int n = count / item.unit();
            if (stock != null && item.stock() != null) {
                n = stock.ready(player, item) ? Math.min(n, stock.sellable(player, item)) : 0;
            }
            if (n > 0) {
                units.put(item, n);
            }
        });
        return units;
    }

    /** Money for selling the whole stack (whole units only), or -1 when the shop doesn't buy it. */
    public double worth(Player player, ItemStack stack) {
        return catalog.sellableFor(stack).filter(i -> player == null || canAccess(player, i))
                .map(i -> round(stack.getAmount() / i.unit() * sellPrice(i))).orElse(-1.0);
    }

    public double previewTotal(Map<ShopItem, Integer> preview) {
        double total = 0;
        for (Map.Entry<ShopItem, Integer> e : preview.entrySet()) {
            total += e.getValue() * sellPrice(e.getKey());
        }
        return round(total);
    }

    private void log(Player player, ShopItem item, String action, int amount, double money) {
        if (!logTransactions) {
            return;
        }
        db.updateAsync("INSERT INTO " + logTable + " (player, category, item, action, amount, money, created_at) VALUES (?, ?, ?, ?, ?, ?, ?)",
                player.getUniqueId(), item.categoryId(), item.id(), action, amount, money, System.currentTimeMillis());
    }

    /** One row of the transaction log. */
    public record LogEntry(java.util.UUID player, String category, String item, String action, int amount, double money,
                           long time) {
    }

    /** The latest logged transactions, newest first, optionally of one player. */
    public java.util.concurrent.CompletableFuture<List<LogEntry>> recentLog(java.util.UUID player, int limit) {
        String where = player == null ? "" : " WHERE player = ?";
        Object[] params = player == null ? new Object[0] : new Object[]{player};
        return db.selectAsync("SELECT player, category, item, action, amount, money, created_at FROM " + logTable + where
                + " ORDER BY id DESC LIMIT " + Math.max(1, Math.min(100, limit)), rs -> new LogEntry(
                java.util.UUID.fromString(rs.getString("player")), rs.getString("category"), rs.getString("item"),
                rs.getString("action"), rs.getInt("amount"), rs.getDouble("money"), rs.getLong("created_at")), params);
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    // ---- messages ----

    public Placeholders placeholders(ShopItem item) {
        String na = messages.file().getString("not-available", "-");
        return Placeholders.create()
                .add("item", item.displayName())
                .add("unit", item.unit())
                .add("buy", item.canBuy() ? nexus.economy().format(buyPrice(item)) : na)
                .add("sell", item.canSell() ? nexus.economy().format(sellPrice(item)) : na)
                .add("buy_each", item.canBuy() ? nexus.economy().format(buyPrice(item) / item.unit()) : na)
                .add("sell_each", item.canSell() ? nexus.economy().format(sellPrice(item) / item.unit()) : na)
                .add("trend", prices == null ? "0%" : prices.trend(item));
    }

    /** {@link #placeholders(ShopItem)} plus stock and limit values for this player. */
    public Placeholders placeholders(ShopItem item, Player player) {
        Placeholders ph = placeholders(item);
        String unlimited = messages.file().getString("unlimited", "∞");
        StockRule rule = item.stock();
        if (rule == null || stock == null) {
            return ph.add("stock", unlimited).add("stock_max", unlimited).add("buy_left", unlimited)
                    .add("sell_left", unlimited).add("restock", messages.file().getString("restock-never", "never"));
        }
        long until = stock.untilRestock(item, System.currentTimeMillis());
        int remaining = stock.remaining(item);
        int buyLeft = player == null ? Integer.MAX_VALUE : stock.personalBuyLeft(player, item);
        int sellLeft = player == null ? Integer.MAX_VALUE : stock.sellable(player, item);
        return ph.add("stock", rule.limitsStock() ? String.valueOf(remaining) : unlimited)
                .add("stock_max", rule.limitsStock() ? String.valueOf(rule.amount()) : unlimited)
                .add("buy_left", buyLeft == Integer.MAX_VALUE ? unlimited : String.valueOf(buyLeft))
                .add("sell_left", sellLeft == Integer.MAX_VALUE ? unlimited : String.valueOf(sellLeft))
                .add("restock", until < 0 ? messages.file().getString("restock-never", "never")
                        : nexus.time().formatMillis(until));
    }

    public void report(Player player, Transaction t) {
        Placeholders ph = t.item() == null ? Placeholders.create() : placeholders(t.item(), player);
        ph.add("amount", t.items()).add("units", t.units()).add("money", nexus.economy().format(t.money()))
                .add("balance", nexus.economy().format(nexus.economy().getBalance(player)));
        messages.send(player, t.result().messageKey(), ph);
        nexus.sounds().play(player, t.result() == ShopResult.BOUGHT ? "purchase" : t.result().success() ? "success" : "error");
    }

    public void reportSellAll(Player player, List<Transaction> sold) {
        if (sold.isEmpty()) {
            messages.send(player, "error.nothing-to-sell");
            nexus.sounds().play(player, "error");
            return;
        }
        int items = sold.stream().mapToInt(Transaction::items).sum();
        double money = round(sold.stream().mapToDouble(Transaction::money).sum());
        messages.send(player, "shop.sold-all", Placeholders.create().add("amount", items).add("kinds", sold.size())
                .add("money", nexus.economy().format(money))
                .add("balance", nexus.economy().format(nexus.economy().getBalance(player))));
        nexus.sounds().play(player, "success");
    }
}
