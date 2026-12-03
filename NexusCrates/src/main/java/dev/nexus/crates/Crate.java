package dev.nexus.crates;

import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.random.RandomGenerator;

/**
 * A crate from crates.yml.
 *
 * @param keySection the key item definition (material, name, lore, glow...) used to build key items
 * @param blocks     placed crate blocks
 */
public record Crate(String id, String displayName, ItemStack icon, String permission, KeyMode keyMode,
                    Animation animation, boolean preview, ConfigurationSection keySection, List<String> hologram,
                    List<Location> blocks, List<CrateReward> rewards, int order) {

    public double totalWeight() {
        double total = 0;
        for (CrateReward r : rewards) {
            total += r.weight();
        }
        return total;
    }

    /** Chance of a reward in percent. */
    public double chance(CrateReward reward) {
        double total = totalWeight();
        return total <= 0 ? 0 : reward.weight() * 100.0 / total;
    }

    /** Weighted random prize, or null when the crate has none. */
    public CrateReward pick(RandomGenerator random) {
        double total = totalWeight();
        if (total <= 0) {
            return null;
        }
        double roll = random.nextDouble() * total;
        for (CrateReward r : rewards) {
            roll -= r.weight();
            if (roll < 0) {
                return r;
            }
        }
        return rewards.getLast();
    }

    public CrateReward reward(String rewardId) {
        for (CrateReward r : rewards) {
            if (r.id().equalsIgnoreCase(rewardId)) {
                return r;
            }
        }
        return null;
    }

    public boolean isAt(Location loc) {
        for (Location b : blocks) {
            if (b.getWorld() != null && b.getWorld().equals(loc.getWorld()) && b.getBlockX() == loc.getBlockX()
                    && b.getBlockY() == loc.getBlockY() && b.getBlockZ() == loc.getBlockZ()) {
                return true;
            }
        }
        return false;
    }
}
