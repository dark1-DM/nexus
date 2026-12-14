package dev.nexus.relationships;

import dev.nexus.core.config.ConfigFile;

/** Values from config.yml. */
public record RelSettings(int proposalHours, int maxPendingTo, int maxPendingFrom, int redeclineHours, int divorceCooldownDays, int tpCooldownSeconds, boolean tpEnabled,
                          boolean perksEnabled, int perkRadius, int perkMinutes, int perkDailyCap, int perkMinAgeHours, boolean blockSameAddress, int kissCooldownSeconds) {

    public static RelSettings from(ConfigFile f) {
        return new RelSettings(Math.max(1, f.getInt("proposal-expire-hours", 24)), Math.max(1, f.getInt("max-pending-per-player", 5)),
                Math.max(1, f.getInt("max-pending-sent", 3)), Math.max(0, f.getInt("after-decline-hours", 24)), Math.max(0, f.getInt("divorce-cooldown-days", 3)),
                Math.max(0, f.getInt("teleport.cooldown-seconds", 60)), f.getBoolean("teleport.enabled", true), f.getBoolean("perks.enabled", true),
                Math.max(2, f.getInt("perks.radius", 24)), Math.max(1, f.getInt("perks.minutes-together", 10)), Math.max(1, f.getInt("perks.daily-cap", 3)),
                Math.max(0, f.getInt("perks.min-age-hours", 24)), f.getBoolean("perks.block-same-address", true), Math.max(0, f.getInt("kiss-cooldown-seconds", 300)));
    }
}
