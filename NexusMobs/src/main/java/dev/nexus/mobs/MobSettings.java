package dev.nexus.mobs;

import dev.nexus.core.config.ConfigFile;

/** Plugin-wide settings from config.yml. */
public record MobSettings(int maxAlive, int maxPerChunk, double rewardRange, double minDamageShare, boolean awardProgress,
                          boolean naturalEnabled, int naturalIntervalSeconds, int spawnerTickSeconds, int killRetentionDays,
                          int chaseIntervalTicks, int maxChasing) {

    public static MobSettings from(ConfigFile c) {
        return new MobSettings(Math.max(1, c.getInt("limits.max-alive", 300)), Math.max(1, c.getInt("limits.max-per-chunk", 12)),
                Math.max(8, c.getDouble("rewards.range", 64)), Math.max(0, Math.min(1, c.getDouble("rewards.min-damage-share", 0.0))),
                c.getBoolean("rewards.award-progress", true),
                c.getBoolean("natural.enabled", true), Math.max(5, c.getInt("natural.interval-seconds", 20)),
                Math.max(1, c.getInt("spawners.tick-seconds", 2)), Math.max(1, c.getInt("kills.retention-days", 30)),
                Math.max(2, c.getInt("chase.interval-ticks", 10)), Math.max(1, c.getInt("chase.max-active", 60)));
    }
}
