package dev.nexus.playershops;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Values from config.yml. Prices are cents. */
public record ShopSettings(int maxListings, long minPriceCents, long maxPriceCents, int taxPercent, Set<Material> bannedItems, int maxItemBytes) {

    public static ShopSettings from(ConfigFile f) {
        Set<Material> banned = new HashSet<>();
        for (String name : f.getStringList("banned-items")) {
            Material m = Material.matchMaterial(name.toUpperCase(Locale.ROOT));
            if (m != null) {
                banned.add(m);
            }
        }
        return new ShopSettings(Math.max(1, Math.min(54, f.getInt("max-listings", 27))), Math.max(1, Math.round(f.getDouble("min-price", 0.01) * 100)),
                Math.max(1, Math.round(f.getDouble("max-price", 1_000_000_000) * 100)), Math.max(0, Math.min(50, f.getInt("tax-percent", 5))), Set.copyOf(banned),
                Math.max(512, f.getInt("max-item-bytes", 8192)));
    }
}
