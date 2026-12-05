package dev.nexus.crates;

import java.util.Locale;

/** How opening a crate looks. */
public enum Animation {
    /** Items scroll sideways and slow down on the prize. */
    ROLL,
    /** The centre slot flicks through prizes and slows down on the winner. */
    SHUFFLE,
    /** Slots fill up with random prizes from left to right; the prize appears in the middle (Stage 5). */
    CASCADE,
    /** Every slot shows the same flickering prize until it settles on the winner (Stage 5). */
    FLASH,
    /** No menu: the prize is given straight away. */
    INSTANT;

    public static Animation parse(String s) {
        try {
            return valueOf(s.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException | NullPointerException e) {
            return ROLL;
        }
    }
}
