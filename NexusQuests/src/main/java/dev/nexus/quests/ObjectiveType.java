package dev.nexus.quests;

import java.util.Locale;
import java.util.Map;

/** What a quest objective counts. */
public enum ObjectiveType {
    /** Kill mobs or players (targets: entity types, PLAYER, or MythicMobs ids as mythicmobs:Name). */
    KILL,
    /** Break natural blocks, not ones a player placed (targets: materials). */
    MINE,
    /** Break any block (targets: materials). */
    BREAK,
    /** Harvest fully grown crops, melons, pumpkins and similar (targets: block materials such as WHEAT). */
    FARM,
    /** Catch fish or other items with a fishing rod (targets: item materials). */
    FISH,
    /** Craft items (targets: result materials; counts result items). */
    CRAFT,
    /** Take smelted items out of a furnace (targets: result materials). */
    SMELT,
    /** Breed animals (targets: entity types). */
    BREED,
    /** Tame animals (targets: entity types). */
    TAME,
    /** Place blocks (targets: materials). */
    PLACE,
    /** Eat or drink (targets: item materials). */
    CONSUME,
    /** Enchant items at a table (targets: item materials; counts levels spent). */
    ENCHANT,
    /** Have items in the inventory (targets: materials or custom items such as nexus:ruby); {@code take: true} removes them on claim. */
    COLLECT,
    /** Reach a place ({@code location: {world, x, y, z, radius}}). */
    VISIT,
    /** Talk to an NPC (targets: Citizens NPC ids or names). */
    NPC,
    /** Complete other quests (targets: quest ids; none = any quest). */
    COMPLETE;

    private static final Map<String, ObjectiveType> ALIASES = Map.of("NPC_INTERACT", NPC, "INTERACT", NPC, "TALK", NPC,
            "COMPLETE_QUEST", COMPLETE, "QUEST", COMPLETE, "HARVEST", FARM, "EAT", CONSUME, "GATHER", COLLECT, "HAVE", COLLECT,
            "REACH", VISIT);

    public static ObjectiveType parse(String s) {
        if (s == null) {
            return null;
        }
        String v = s.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        if (ALIASES.containsKey(v)) {
            return ALIASES.get(v);
        }
        try {
            return valueOf(v);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
