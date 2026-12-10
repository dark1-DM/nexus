package dev.nexus.core.progress;

/** What a player did. The {@code key} of a {@link NexusProgressEvent} names the material or entity type. */
public enum ProgressType {
    /** Broke a block; key = block material. Check {@link NexusProgressEvent#playerPlaced()} before rewarding. */
    BLOCK_BREAK,
    /** Placed a block; key = block material. */
    BLOCK_PLACE,
    /** Harvested a fully grown crop (also fired as BLOCK_BREAK); key = crop material. */
    HARVEST,
    /** Killed a mob; key = entity type. */
    MOB_KILL,
    /** Killed another player; key = "PLAYER". */
    PLAYER_KILL,
    /** Crafted items; key = result material, amount = items crafted. */
    CRAFT,
    /** Caught something with a rod; key = caught item material (or entity type). */
    FISH,
    /** Took smelted items out of a furnace; key = result material. */
    SMELT,
    /** Enchanted an item at a table; key = item material, amount = levels spent. */
    ENCHANT,
    /** Bred two animals; key = entity type. */
    BREED,
    /** Tamed an animal; key = entity type. */
    TAME,
    /** Ate or drank an item; key = item material. */
    CONSUME,
    /** Damage dealt to entities; key = entity type, amount = damage rounded. */
    DAMAGE_DEALT,
    /** Shot a bow or crossbow and hit an entity; key = entity type. */
    PROJECTILE_HIT,
    /** Took damage from a mob or another player (directly or by their projectile); key = attacker's entity type,
     *  amount = final damage rounded. Never fired for self-inflicted damage. */
    DAMAGE_TAKEN,
    /** Anything another plugin reports through {@link CustomProgress}; key = a namespaced id such as
     *  {@code nexusdungeons:floor_cleared} (lower case allowed). Since API 10. */
    CUSTOM
}
