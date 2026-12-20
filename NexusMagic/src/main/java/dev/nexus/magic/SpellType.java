package dev.nexus.magic;

/** How a spell works. */
public enum SpellType {
    /** A bolt along the line of sight that hurts the first living thing it meets. */
    PROJECTILE,
    /** Hits everything around the caster, through a shared ability action such as SHOCKWAVE. */
    AREA,
    /** Effects on the caster. */
    BUFF,
    /** Calls helpers that vanish after a while. */
    SUMMON,
    /** Movement and other tricks (BLINK, LEAP, DASH, HEAL). */
    UTILITY
}
