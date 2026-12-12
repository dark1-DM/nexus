package dev.nexus.reputation;

import dev.nexus.core.config.ConfigFile;

import java.util.ArrayList;
import java.util.List;

/** Values from config.yml. */
public record ReputationSettings(long pairCooldownMs, long minPlaytimeMs, boolean requireDeal, int dealPoints, long minDealCents, int dealPairPerDay, int dealDailyCap,
                                 int maxComment, List<Level> levels) {

    public record Level(int min, String name) {
    }

    public static ReputationSettings from(ConfigFile f) {
        List<Level> levels = new ArrayList<>();
        var sec = f.getSection("levels");
        if (sec != null) {
            for (String k : sec.getKeys(false)) {
                try {
                    levels.add(new Level(Integer.parseInt(k), sec.getString(k, k)));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        if (levels.isEmpty()) {
            levels.add(new Level(Integer.MIN_VALUE, "Unknown"));
        }
        levels.sort(java.util.Comparator.comparingInt(Level::min));
        return new ReputationSettings(Math.max(0, f.getInt("pair-cooldown-hours", 24)) * 3_600_000L, Math.max(0, f.getInt("min-playtime-minutes", 60)) * 60_000L,
                f.getBoolean("require-deal", false), Math.max(0, Math.min(5, f.getInt("deal.points", 1))), Math.max(0, Math.round(f.getDouble("deal.min-amount", 10) * 100)),
                Math.max(1, f.getInt("deal.max-points-per-pair-per-day", 1)), Math.max(1, f.getInt("deal.max-points-per-player-per-day", 10)),
                Math.max(0, Math.min(200, f.getInt("max-comment-length", 80))), List.copyOf(levels));
    }

    public String levelName(int score) {
        String out = levels.get(0).name();
        for (Level l : levels) {
            if (score >= l.min()) {
                out = l.name();
            }
        }
        return out;
    }
}
