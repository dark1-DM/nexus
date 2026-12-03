package dev.nexus.quests;

import dev.nexus.core.reward.RewardBundle;
import org.bukkit.Material;

import java.util.List;

/**
 * A quest from quests.yml.
 *
 * @param group        display category from config.yml {@code groups} ("" for none)
 * @param minLevel     quest level needed (see {@code levels} in config.yml)
 * @param questXp      quest XP given on completion
 * @param cooldownSeconds repeatable quests: time after completing before it can be done again
 * @param maxCompletions  repeatable quests: how often it can be done (0 = no limit)
 * @param next         quest that starts right after this one is claimed (a chain), or ""
 * @param npcs         Citizens NPC ids or names that hand out this quest; empty = no NPC
 * @param needsAccept  the player must accept it (at an NPC, in the menu or with /quests accept)
 * @param turnInAtNpc  the reward is only handed over at one of its NPCs
 */
public record Quest(String id, QuestCategory category, String group, String name, Material icon, List<String> description,
                    List<Objective> objectives, String permission, List<String> requires, int weight, RewardBundle rewards,
                    int minLevel, long questXp, long cooldownSeconds, int maxCompletions, String next, List<String> npcs,
                    boolean needsAccept, boolean turnInAtNpc) {

    public boolean hasNpc() {
        return !npcs.isEmpty();
    }

    public boolean givenBy(String npcId, String npcName) {
        for (String n : npcs) {
            if (n.equalsIgnoreCase(npcId) || npcName != null && n.equalsIgnoreCase(npcName)) {
                return true;
            }
        }
        return false;
    }
}
