package dev.nexus.duels;

/** Rating arithmetic. Pure, so the numbers can be checked without a server. */
public final class Elo {

    private Elo() {
    }

    /** Chance that a player rated {@code mine} beats one rated {@code theirs}. */
    public static double expected(int mine, int theirs) {
        return 1.0 / (1.0 + Math.pow(10.0, (theirs - mine) / 400.0));
    }

    /** Rating change of the winner for a decided match; the loser loses the same amount. At least 1, so a win is never worth nothing. */
    public static int delta(int winner, int loser, int k) {
        double gain = k * (1.0 - expected(winner, loser));
        return Math.max(1, (int) Math.round(gain));
    }
}
