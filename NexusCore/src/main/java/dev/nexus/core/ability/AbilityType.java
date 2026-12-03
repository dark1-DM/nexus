package dev.nexus.core.ability;

/** Kinds of active abilities shared by NexusOrigins and NexusItems. Settings in braces. */
public enum AbilityType {
    /** Launches the player where they look ({@code strength}, {@code lift}). */
    DASH,
    /** Jumps high ({@code strength}, {@code forward}). */
    LEAP,
    /** Heals {@code amount} health points. */
    HEAL,
    /** Gives the player potion effects ({@code effects: [{effect, amplifier, seconds}]}). */
    EFFECTS,
    /** Shoots a small fireball ({@code speed}, {@code incendiary}). */
    FIREBALL,
    /** Teleports up to {@code distance} blocks where the player looks, to a safe spot. */
    BLINK,
    /** Damages ({@code damage}) and pushes ({@code knockback}) nearby mobs and players within {@code radius}. */
    SHOCKWAVE,
    /** Strikes lightning on the target (the hit entity, or what the player looks at within {@code range}); {@code damage}. */
    LIGHTNING,
    /** Gives the target potion effects ({@code effects}, {@code range}). */
    TARGET_EFFECTS,
    /** Runs commands ({@code commands: [...]}, {@code as: console|player}); {player} and {target} are replaced. */
    COMMAND,
    /** Casts a MythicMobs skill by its id ({@code skill}); needs MythicMobs. */
    MYTHIC_SKILL
}
