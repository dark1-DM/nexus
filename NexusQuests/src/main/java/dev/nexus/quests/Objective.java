package dev.nexus.quests;

import dev.nexus.core.util.Area;

import dev.nexus.core.progress.KeyFilter;
import org.bukkit.Location;

import java.util.List;
import java.util.Locale;

/**
 * One goal of a quest.
 *
 * @param targets the targets as written in quests.yml (shown in objective text; quest ids, NPC ids and custom item ids)
 * @param filter  the targets as a {@link KeyFilter} for event keys (empty = anything)
 * @param area    where a VISIT objective is (null for other types)
 * @param take    COLLECT: the items are taken when the reward is claimed
 */
public record Objective(ObjectiveType type, List<String> targets, KeyFilter filter, int amount, String description,
                        Area area, boolean take) {

    public boolean matches(ObjectiveType t, String target) {
        if (type != t) {
            return false;
        }
        return switch (type) {
            case NPC, COMPLETE -> targets.isEmpty() || targets.stream().anyMatch(x -> x.equalsIgnoreCase(target));
            default -> filter.matches(target == null ? "" : target.toUpperCase(Locale.ROOT)) || targets.stream()
                    .anyMatch(x -> x.contains(":") && x.equalsIgnoreCase(target));
        };
    }
}
