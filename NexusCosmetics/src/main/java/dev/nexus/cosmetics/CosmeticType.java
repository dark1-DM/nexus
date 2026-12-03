package dev.nexus.cosmetics;

import java.util.Locale;

/** The six kinds of cosmetic. A player wears at most one of each. */
public enum CosmeticType {
    /** Loops around the player. */
    PARTICLE(true),
    /** Loops behind a moving player. */
    TRAIL(true),
    /** Plays once when the player joins. */
    JOIN(false),
    /** Plays once where the player's victim dies. */
    KILL(false),
    /** Plays once when the player wins something (config.yml victory.triggers). */
    VICTORY(false),
    /** A mob that follows the player. */
    PET(false);

    private final boolean looping;

    CosmeticType(boolean looping) {
        this.looping = looping;
    }

    /** Lower-case id used in files, commands, permissions and placeholders. */
    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public boolean looping() {
        return looping;
    }

    /** True for types that play an animation once (join, kill, victory). */
    public boolean oneShot() {
        return this == JOIN || this == KILL || this == VICTORY;
    }

    public static CosmeticType parse(String id) {
        if (id == null) {
            return null;
        }
        String key = id.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        key = switch (key) {
            case "PARTICLES", "EFFECT", "EFFECTS", "AURA" -> "PARTICLE";
            case "TRAILS" -> "TRAIL";
            case "PETS" -> "PET";
            default -> key;
        };
        try {
            return valueOf(key);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
