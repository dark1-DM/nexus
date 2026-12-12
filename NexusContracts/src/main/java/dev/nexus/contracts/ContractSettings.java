package dev.nexus.contracts;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Values from config.yml. Rewards are cents. */
public record ContractSettings(int maxActive, long minRewardCents, long maxRewardCents, int taxPercent, int defaultDays, int maxDays, Set<Material> bannedItems,
                               long bountyPairCooldownMs, int maxItemAmount, boolean requireAtomic) {

    public static ContractSettings from(ConfigFile f) {
        Set<Material> banned = new HashSet<>();
        for (String name : f.getStringList("banned-items")) {
            Material m = Material.matchMaterial(name.toUpperCase(Locale.ROOT));
            if (m != null) {
                banned.add(m);
            }
        }
        return new ContractSettings(Math.max(1, f.getInt("max-active-per-player", 10)), Math.max(1, Math.round(f.getDouble("min-reward", 10) * 100)),
                Math.max(1, Math.round(f.getDouble("max-reward", 1_000_000) * 100)), Math.max(0, Math.min(50, f.getInt("tax-percent", 5))),
                Math.max(1, f.getInt("default-days", 7)), Math.max(1, f.getInt("max-days", 30)), Set.copyOf(banned),
                Math.max(0, f.getInt("bounty.same-victim-cooldown-minutes", 60)) * 60_000L, Math.max(1, Math.min(2304, f.getInt("max-item-amount", 576))),
                f.getBoolean("require-atomic-economy", true));
    }
}
