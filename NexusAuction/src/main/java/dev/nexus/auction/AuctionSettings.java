package dev.nexus.auction;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.util.TimeFormatter;
import org.bukkit.Material;

import java.util.HashSet;
import java.util.Set;

/** Values from NexusAuction's config.yml. */
public record AuctionSettings(long durationMillis, int defaultLimit, double minPrice, double maxPrice,
                              double listingFeePercent, double listingFeeMin, double salesTaxPercent,
                              Set<Material> blacklist, boolean allowDamaged, int historySize, boolean broadcastNew) {

    public static AuctionSettings from(ConfigFile c) {
        long seconds = TimeFormatter.parseSeconds(c.getString("listings.duration", "2d"));
        Set<Material> blocked = new HashSet<>();
        for (String s : c.getStringList("listings.blacklist")) {
            Material m = ItemParser.parseMaterial(s);
            if (m != null) {
                blocked.add(m);
            }
        }
        return new AuctionSettings(
                Math.max(60, seconds <= 0 ? 172_800 : seconds) * 1000L,
                Math.max(0, c.getInt("listings.default-limit", 5)),
                Math.max(0.01, c.getDouble("listings.min-price", 1)),
                Math.max(0.01, c.getDouble("listings.max-price", 1_000_000_000)),
                clampPercent(c.getDouble("fees.listing-fee-percent", 0)),
                Math.max(0, c.getDouble("fees.listing-fee-minimum", 0)),
                clampPercent(c.getDouble("fees.sales-tax-percent", 5)),
                blocked,
                c.getBoolean("listings.allow-damaged-items", true),
                Math.max(1, c.getInt("history.size", 45)),
                c.getBoolean("listings.broadcast-new", false));
    }

    private static double clampPercent(double v) {
        return Math.max(0, Math.min(100, v));
    }

    public double listingFee(double price) {
        if (listingFeePercent <= 0 && listingFeeMin <= 0) {
            return 0;
        }
        return round(Math.max(listingFeeMin, price * listingFeePercent / 100.0));
    }

    public double tax(double price) {
        return round(price * salesTaxPercent / 100.0);
    }

    public static double round(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
