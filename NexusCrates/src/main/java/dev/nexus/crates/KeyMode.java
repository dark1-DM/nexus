package dev.nexus.crates;

import java.util.Locale;

/** Which keys open a crate. */
public enum KeyMode {
    /** Only key items. */
    PHYSICAL,
    /** Only keys stored on the player (no item). */
    VIRTUAL,
    /** Either; a held key item is used first. */
    ANY;

    public boolean physical() {
        return this != VIRTUAL;
    }

    public boolean virtual() {
        return this != PHYSICAL;
    }

    public static KeyMode parse(String s) {
        try {
            return valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            return ANY;
        }
    }
}
