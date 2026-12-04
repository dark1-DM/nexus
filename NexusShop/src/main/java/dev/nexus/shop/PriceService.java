package dev.nexus.shop;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Optional dynamic pricing. Every unit bought raises an item's demand by one and every unit sold lowers it by one;
 * the price multiplier is {@code 1 + step * demand}, kept between the configured minimum and maximum. Demand drifts
 * back towards zero over time ({@code recovery-per-hour}), so prices return to the shop.yml values when trading
 * stops. Buy and sell prices share the multiplier, so selling never pays more than buying costs.
 */
public final class PriceService {

    /** Demand of one item and when it was last brought up to date. */
    private record Demand(double value, long updated) {
    }

    private final Plugin plugin;
    private final DatabaseService db;
    private final String table;
    private final Map<String, Demand> demand = new ConcurrentHashMap<>();
    private volatile Settings settings = Settings.OFF;

    /** Dynamic pricing settings from config.yml {@code dynamic-pricing}. */
    public record Settings(boolean enabled, double step, double min, double max, double recoveryPerHour,
                           Set<String> only, Set<String> exclude) {
        static final Settings OFF = new Settings(false, 0, 1, 1, 0, Set.of(), Set.of());

        static Settings read(ConfigFile config) {
            double min = Math.max(0.01, config.getDouble("dynamic-pricing.min-multiplier", 0.5));
            double max = Math.max(min, config.getDouble("dynamic-pricing.max-multiplier", 2.0));
            return new Settings(config.getBoolean("dynamic-pricing.enabled", false),
                    Math.max(0, config.getDouble("dynamic-pricing.step", 0.002)), min, max,
                    Math.max(0, Math.min(1, config.getDouble("dynamic-pricing.recovery-per-hour", 0.05))),
                    keys(config.getStringList("dynamic-pricing.only")),
                    keys(config.getStringList("dynamic-pricing.exclude")));
        }

        private static Set<String> keys(List<String> list) {
            return Set.copyOf(list.stream().map(s -> s.toLowerCase(Locale.ROOT)).toList());
        }
    }

    public PriceService(Plugin plugin, DatabaseService db) throws SQLException {
        this.plugin = plugin;
        this.db = db;
        this.table = db.table("shop_prices");
        db.migrate("shop-prices", List.of(Migration.of(1, "create dynamic shop prices", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "item_key VARCHAR(140) NOT NULL PRIMARY KEY, "
                        + "demand DOUBLE NOT NULL, "
                        + "updated BIGINT NOT NULL)"))));
        db.select("SELECT item_key, demand, updated FROM " + table, rs -> {
            demand.put(rs.getString("item_key"), new Demand(rs.getDouble("demand"), rs.getLong("updated")));
            return null;
        });
    }

    public void configure(ConfigFile config) {
        settings = Settings.read(config);
    }

    public Settings settings() {
        return settings;
    }

    /** Whether this item's price moves with demand. */
    public boolean dynamic(ShopItem item) {
        Settings s = settings;
        if (!s.enabled()) {
            return false;
        }
        String key = StockService.key(item);
        if (s.exclude().contains(key) || s.exclude().contains(item.categoryId() + ":*")) {
            return false;
        }
        return s.only().isEmpty() || s.only().contains(key) || s.only().contains(item.categoryId() + ":*");
    }

    /** The current price multiplier (1 when the item is not dynamic). */
    public double multiplier(ShopItem item) {
        if (!dynamic(item)) {
            return 1.0;
        }
        return multiplier(settings, demandNow(StockService.key(item), System.currentTimeMillis()));
    }

    static double multiplier(Settings s, double demand) {
        return Math.max(s.min(), Math.min(s.max(), 1.0 + s.step() * demand));
    }

    public double buyPrice(ShopItem item) {
        return item.canBuy() ? round(item.buyPrice() * multiplier(item)) : item.buyPrice();
    }

    public double sellPrice(ShopItem item) {
        return item.canSell() ? round(item.sellPrice() * multiplier(item)) : item.sellPrice();
    }

    /** Records a trade: positive units for purchases, negative for sales. */
    public void record(ShopItem item, int units) {
        if (!dynamic(item) || units == 0) {
            return;
        }
        String key = StockService.key(item);
        long now = System.currentTimeMillis();
        Settings s = settings;
        // Demand beyond what moves the price to its limits only delays recovery, so it is capped there.
        double cap = s.step() <= 0 ? 0 : Math.max((s.max() - 1) / s.step(), (1 - s.min()) / s.step());
        Demand next = demand.compute(key, (k, old) -> {
            double current = old == null ? 0 : decayed(old, now, s.recoveryPerHour());
            return new Demand(Math.max(-cap, Math.min(cap, current + units)), now);
        });
        save(key, next);
    }

    /** Puts an item back on its shop.yml price. */
    public void reset(ShopItem item) {
        String key = StockService.key(item);
        demand.remove(key);
        db.updateAsync("DELETE FROM " + table + " WHERE item_key = ?", key);
    }

    /** Signed demand right now (after recovery). */
    public double demand(ShopItem item) {
        return demandNow(StockService.key(item), System.currentTimeMillis());
    }

    private double demandNow(String key, long now) {
        Demand d = demand.get(key);
        return d == null ? 0 : decayed(d, now, settings.recoveryPerHour());
    }

    static double decayed(Demand d, long now, double recoveryPerHour) {
        double hours = Math.max(0, now - d.updated()) / 3_600_000.0;
        return d.value() * Math.pow(1 - recoveryPerHour, hours);
    }

    static double decayed(double value, long since, long now, double recoveryPerHour) {
        return decayed(new Demand(value, since), now, recoveryPerHour);
    }

    private void save(String key, Demand d) {
        db.updateAsync(db.type().upsert(table, List.of("item_key"), List.of("item_key", "demand", "updated")),
                key, d.value(), d.updated()).whenComplete((n, e) -> {
                    if (e != null) {
                        plugin.getLogger().log(Level.WARNING, "Could not save the dynamic price of " + key, e);
                    }
                });
    }

    /** Price change against shop.yml as text, e.g. "+12%", "-4%" or "0%". */
    public String trend(ShopItem item) {
        long pct = Math.round((multiplier(item) - 1.0) * 100);
        return (pct > 0 ? "+" : "") + pct + "%";
    }

    private static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
