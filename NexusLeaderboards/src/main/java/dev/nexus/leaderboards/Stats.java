package dev.nexus.leaderboards;

/** A player's combat counters. */
public record Stats(int kills, int deaths, int streak, int bestStreak) {

    public static final Stats ZERO = new Stats(0, 0, 0, 0);

    public double kdr() {
        return deaths == 0 ? kills : (double) kills / deaths;
    }
}
