package dev.nexus.alchemy;

import dev.nexus.core.config.ConfigFile;

public record AlchemySettings(int maxContents, int maxAmplifier, int maxSickness, int sicknessDecaySeconds, boolean blockInCombat, int stationsPerPlayer,
                              double qualityNoise, boolean showHiddenHints, int saveSeconds) {

    public static AlchemySettings from(ConfigFile c) {
        return new AlchemySettings(Math.max(2, Math.min(27, c.getInt("cauldron.max-items", 8))), Math.max(0, Math.min(255, c.getInt("effects.max-amplifier", 10))),
                Math.max(1, c.getInt("sickness.limit", 4)), Math.max(5, c.getInt("sickness.decay-seconds", 90)), c.getBoolean("combat.block-drinking", true),
                Math.max(1, c.getInt("limits.stations-per-player", 6)), Math.max(0, c.getDouble("quality.noise", 0.6)), c.getBoolean("recipes.show-hidden-hints", true),
                Math.max(5, c.getInt("save-seconds", 30)));
    }
}
