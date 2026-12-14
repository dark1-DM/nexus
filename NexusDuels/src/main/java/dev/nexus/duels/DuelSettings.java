package dev.nexus.duels;

import dev.nexus.core.config.ConfigFile;

import java.util.List;
import java.util.Locale;

/** Values from config.yml. */
public record DuelSettings(int countdownSeconds, int requestSeconds, int defaultBestOf, int maxBestOf, int timeLimitSeconds, boolean healBetweenRounds,
                           boolean wagers, long minWagerCents, long maxWagerCents, double taxPercent,
                           int startRating, int kFactor, int pairCapPerDay, boolean requireDifferentAddress, int placementGames,
                           List<String> blockedCommands, int minRequestGapSeconds) {

    public static DuelSettings from(ConfigFile f) {
        int max = Math.max(1, f.getInt("match.max-best-of", 5));
        int def = Math.max(1, Math.min(max, f.getInt("match.default-best-of", 1)));
        return new DuelSettings(Math.max(0, f.getInt("match.countdown-seconds", 5)), Math.max(5, f.getInt("match.request-expire-seconds", 60)), def | 1, max | 1,
                Math.max(30, f.getInt("match.time-limit-seconds", 600)), f.getBoolean("match.heal-between-rounds", true),
                f.getBoolean("wager.enabled", true), Math.round(Math.max(0.01, f.getDouble("wager.min", 10)) * 100), Math.round(Math.max(0.01, f.getDouble("wager.max", 100000)) * 100),
                Math.max(0, Math.min(50, f.getDouble("wager.tax-percent", 5))),
                f.getInt("ranked.start-rating", 1000), Math.max(1, f.getInt("ranked.k-factor", 32)), Math.max(0, f.getInt("ranked.pair-cap-per-day", 3)),
                f.getBoolean("ranked.require-different-address", true), Math.max(0, f.getInt("ranked.placement-games", 0)),
                f.getStringList("match.blocked-commands").stream().map(s -> s.toLowerCase(Locale.ROOT).replaceFirst("^/", "")).toList(),
                Math.max(0, f.getInt("match.request-gap-seconds", 10)));
    }
}
