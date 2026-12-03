package dev.nexus.core.util;

import org.bukkit.entity.Player;

/** Vanilla experience maths: points needed per level and a player's total points from their level and bar. */
public final class Experience {

    private Experience() {
    }

    /** Points needed to go from {@code level} to the next one. */
    public static int toNext(int level) {
        if (level >= 31) {
            return 9 * level - 158;
        }
        if (level >= 16) {
            return 5 * level - 38;
        }
        return 2 * level + 7;
    }

    /** Points needed to reach {@code level} from zero. */
    public static long forLevel(int level) {
        long l = Math.max(0, level);
        if (l >= 32) {
            return Math.round(4.5 * l * l - 162.5 * l + 2220);
        }
        if (l >= 17) {
            return Math.round(2.5 * l * l - 40.5 * l + 360);
        }
        return l * l + 6 * l;
    }

    /** The player's total experience points (level plus the filled part of the bar). */
    public static long total(Player player) {
        return forLevel(player.getLevel()) + Math.round(toNext(player.getLevel()) * (double) player.getExp());
    }
}
