package dev.nexus.loot;

import dev.nexus.core.reward.RewardBundle;

/**
 * One line of a table.
 *
 * @param luckWeight added to the weight per point of luck (negative lowers it); the result is never below 0
 * @param count      multiplies the item amounts and the money of {@code reward}
 * @param nested     id of another table to roll instead of {@code reward}, or null
 */
public record LootEntry(String id, double weight, double luckWeight, Range count, RewardBundle reward, String nested,
                        Conditions conditions) {

    public double weightFor(double luck) {
        return Math.max(0, weight + luckWeight * luck);
    }
}
