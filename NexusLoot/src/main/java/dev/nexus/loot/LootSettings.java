package dev.nexus.loot;

import dev.nexus.core.config.ConfigFile;

/** Values from config.yml. */
public record LootSettings(int maxNesting, int maxPicksPerTable, int maxEntriesPerRoll, int simulateMax, int poolSeconds,
                           int needGreedSeconds, double auditSample) {

    public static LootSettings from(ConfigFile f) {
        return new LootSettings(Math.max(1, f.getInt("limits.max-nesting", 4)), Math.max(1, f.getInt("limits.max-picks-per-table", 20)),
                Math.max(1, f.getInt("limits.max-entries-per-roll", 200)), Math.max(100, f.getInt("limits.simulate-max", 100000)),
                Math.max(10, f.getInt("distribution.pool-seconds", 120)), Math.max(5, f.getInt("distribution.need-greed-seconds", 30)),
                Math.max(0, Math.min(1, f.getDouble("audit-sample", 0.0))));
    }
}
