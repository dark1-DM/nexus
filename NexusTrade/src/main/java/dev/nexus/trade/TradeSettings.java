package dev.nexus.trade;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Values from config.yml, read once per reload. */
public record TradeSettings(int requestExpireSeconds, int requestCooldownSeconds, int countdownSeconds, int sessionTimeoutSeconds,
                            double maxDistance, Set<String> disabledWorlds, int maxItems, Set<Material> blockedMaterials,
                            boolean allowMoney, double maxMoney, double taxPercent, double fee, int retentionDays) {

    public static TradeSettings from(ConfigFile config) {
        Set<Material> blocked = new HashSet<>();
        for (String name : config.getStringList("items.blocked-materials")) {
            Material m = Material.matchMaterial(name);
            if (m != null) {
                blocked.add(m);
            }
        }
        Set<String> worlds = new HashSet<>();
        for (String w : config.getStringList("trade.disabled-worlds")) {
            worlds.add(w.toLowerCase(Locale.ROOT));
        }
        return new TradeSettings(
                Math.max(5, config.getInt("trade.request-expire-seconds", 60)),
                Math.max(0, config.getInt("trade.request-cooldown-seconds", 5)),
                Math.max(1, config.getInt("trade.countdown-seconds", 3)),
                Math.max(30, config.getInt("trade.session-timeout-seconds", 300)),
                Math.max(0, config.getDouble("trade.max-distance", 0)),
                worlds,
                Math.max(1, Math.min(16, config.getInt("items.max-items", 16))),
                blocked,
                config.getBoolean("money.enabled", true),
                Math.max(0, config.getDouble("money.max", 0)),
                Math.max(0, Math.min(100, config.getDouble("money.tax-percent", 0))),
                Math.max(0, config.getDouble("costs.fee", 0)),
                Math.max(0, config.getInt("history.retention-days", 90)));
    }
}
