package dev.nexus.kits;

import dev.nexus.core.reward.RewardBundle;
import org.bukkit.Material;

import java.util.List;

/**
 * A kit from kits.yml.
 *
 * @param cooldownSeconds seconds between claims; 0 = no cooldown
 * @param oneTime         can be claimed only once ever
 * @param permission      node needed to claim (empty = everyone)
 * @param firstJoin       given automatically on a player's first join
 * @param availableFrom   epoch millis before which the kit can't be claimed (0 = no start)
 * @param availableUntil  epoch millis after which the kit can't be claimed (0 = no end)
 */
public record Kit(String id, String displayName, Material icon, List<String> description, String permission,
                  long cooldownSeconds, boolean oneTime, double cost, boolean firstJoin, int order,
                  RewardBundle rewards, long availableFrom, long availableUntil) {

    public boolean isTimed() {
        return availableFrom > 0 || availableUntil > 0;
    }

    public boolean notStartedAt(long now) {
        return availableFrom > 0 && now < availableFrom;
    }

    public boolean endedAt(long now) {
        return availableUntil > 0 && now >= availableUntil;
    }
}
