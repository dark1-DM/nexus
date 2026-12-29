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
                    List<Location> blocks, List<CrateReward> rewards, int order, Pity pity, List<Milestone> milestones,
                    int dailyLimit, boolean once, int cooldownMinutes) {

    /** True when a player's earlier openings decide whether they may open it again. */
    public boolean restricted() {
        return once || cooldownMinutes > 0;
    }

    /** A crate without pity, milestones or a daily limit. */
    public Crate(String id, String displayName, ItemStack icon, String permission, KeyMode keyMode, Animation animation,
                 boolean preview, ConfigurationSection keySection, List<String> hologram, List<Location> blocks,
                 List<CrateReward> rewards, int order) {
        this(id, displayName, icon, permission, keyMode, animation, preview, keySection, hologram, blocks, rewards, order,
                new Pity(0, java.util.Set.of()), List.of(), 0, false, 0);
    }

    /**
     * Pity (Stage 5): after {@code after} openings without a prize of one of {@code rarities}, the next opening
     * is a prize of those rarities (picked by weight among them).
     */
    public record Pity(int after, java.util.Set<String> rarities) {
        public boolean enabled() {
            return after > 0 && !rarities.isEmpty();
        }
    }

    /** A bonus for reaching {@code opens} openings of this crate; {@code repeat} gives it every {@code opens} again. */
    public record Milestone(String id, String name, int opens, boolean repeat,
                            dev.nexus.core.reward.RewardBundle rewards) {
        public boolean reachedAt(int total) {
            return opens > 0 && (repeat ? total % opens == 0 : total == opens);
        }
    }

    /** Weighted random prize among {@code candidates}, or null. */
    public CrateReward pickFrom(List<CrateReward> candidates, RandomGenerator random) {
        double total = 0;
        for (CrateReward r : candidates) {
            total += r.weight();
        }
        if (total <= 0) {
            return null;
        }
        double roll = random.nextDouble() * total;
        for (CrateReward r : candidates) {
            roll -= r.weight();
            if (roll < 0) {
                return r;
            }
        }
        return candidates.getLast();
    }

    /** True when {@code reward} counts as a pity prize. */
    public boolean isPityPrize(CrateReward reward) {
        return pity.enabled() && pity.rarities().contains(reward.rarity().toLowerCase(java.util.Locale.ROOT));
    }

    /** The pity pool: prizes of the pity rarities that can be won. */
    public List<CrateReward> pityPool() {
        if (!pity.enabled()) {
            return List.of();
        }
        return rewards.stream().filter(r -> r.weight() > 0 && isPityPrize(r)).toList();
    }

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
