package dev.nexus.shop;

import dev.nexus.core.util.TimeFormatter;
import org.bukkit.configuration.ConfigurationSection;

/**
 * Stock and limits of one shop item (shop.yml {@code stock:}). All amounts are in units; -1 means no limit.
 *
 * @param amount        units the whole server can buy per restock period
 * @param restockMillis length of a restock period (0 = never; only {@code /shop restock} refills)
 * @param perPlayerBuy  units one player can buy per period
 * @param perPlayerSell units one player can sell per period
 * @param sellAddsStock units players sell go back into the stock (up to {@code amount})
 */
public record StockRule(int amount, long restockMillis, int perPlayerBuy, int perPlayerSell, boolean sellAddsStock) {

    public boolean limitsStock() {
        return amount >= 0;
    }

    public boolean limitsPlayers() {
        return perPlayerBuy >= 0 || perPlayerSell >= 0;
    }

    /** Reads a {@code stock:} section; null when it sets no limit at all. */
    public static StockRule parse(ConfigurationSection s) {
        if (s == null) {
            return null;
        }
        int amount = s.getInt("amount", -1);
        String restock = s.getString("restock", "1d");
        long millis = restock == null || restock.isBlank() || restock.equalsIgnoreCase("never")
                ? 0 : TimeFormatter.parseSeconds(restock) * 1000L;
        int buy = s.getInt("per-player", s.getInt("per-player-buy", -1));
        int sell = s.getInt("per-player-sell", -1);
        if (amount < 0 && buy < 0 && sell < 0) {
            return null;
        }
        return new StockRule(Math.max(-1, amount), Math.max(0, millis), Math.max(-1, buy), Math.max(-1, sell),
                s.getBoolean("sell-adds-stock", false));
    }
}
