package dev.nexus.loot.distribution;

import java.util.Locale;

/** How a group shares one table's result. */
public enum DistributionMode {
    /** Every player rolls the table on their own (their own luck and pity). */
    PERSONAL,
    /** One roll; every item goes to a shared pool menu where the first player to click takes it. */
    SHARED_POOL,
    /** One roll; items go to players in turn, continuing where the last roll stopped. */
    ROUND_ROBIN,
    /** One roll; players vote need, greed or pass on each item. */
    NEED_GREED,
    /** One roll; the player who did the most damage picks first (gets the first item), then the next, and so on. */
    DAMAGE_RANKED;

    public static DistributionMode parse(String s, DistributionMode fallback) {
        if (s == null) {
            return fallback;
        }
        try {
            return valueOf(s.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
