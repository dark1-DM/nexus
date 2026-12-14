package dev.nexus.dungeons;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;

public record DungeonSettings(int maxRuns, int tickTicks, double scalePerExtraPlayer, int prepareTimeoutSeconds, boolean checkpointHeal,
                              Material reviveMaterial, String reviveName, int deathProtectionSeconds, int purgeDays, boolean broadcastClears) {

    public static DungeonSettings from(ConfigFile c) {
        Material revive = Material.matchMaterial(c.getString("revive.material", "AMETHYST_SHARD"));
        return new DungeonSettings(Math.max(1, c.getInt("runs.max-active", 4)), Math.max(2, c.getInt("runs.tick-ticks", 10)),
                Math.max(0, c.getDouble("runs.scale-per-extra-player", 0.25)), Math.max(15, c.getInt("runs.prepare-timeout-seconds", 90)),
                c.getBoolean("death.heal-at-checkpoint", true), revive == null ? Material.AMETHYST_SHARD : revive,
                c.getString("revive.name", "<#9d8cff>Revive Shard"), Math.max(0, c.getInt("death.protection-seconds", 4)),
                Math.max(1, c.getInt("records.keep-failed-days", 30)), c.getBoolean("announce.broadcast-clears", false));
    }
}
