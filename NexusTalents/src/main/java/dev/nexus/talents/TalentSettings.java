package dev.nexus.talents;

import dev.nexus.core.config.ConfigFile;

/** Values from config.yml. */
public record TalentSettings(double respecCost, double respecCostPerPoint, int respecCooldownHours, int respecFreeUses, boolean confirmRespec) {

    public static TalentSettings from(ConfigFile f) {
        return new TalentSettings(Math.max(0, f.getDouble("respec.cost", 500)), Math.max(0, f.getDouble("respec.cost-per-point", 0)),
                Math.max(0, f.getInt("respec.cooldown-hours", 24)), Math.max(0, f.getInt("respec.free-uses", 1)), f.getBoolean("respec.confirm", true));
    }
}
