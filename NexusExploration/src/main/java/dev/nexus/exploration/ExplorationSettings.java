package dev.nexus.exploration;

import dev.nexus.core.config.ConfigFile;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public record ExplorationSettings(boolean biomes, boolean caves, int caveDepth, boolean structures, Set<String> ignoredBiomes, Set<String> disabledWorlds,
                                  int checkTicks, int minMove, boolean announce, String sound, boolean relicBroadcast, int relicParticleRadius,
                                  int treasureRadius) {

    public static ExplorationSettings from(ConfigFile c) {
        Set<String> ignored = new HashSet<>();
        for (String s : c.getStringList("discover.ignored-biomes")) {
            ignored.add(s.toLowerCase(Locale.ROOT).replace("minecraft:", ""));
        }
        List<String> disabled = c.getStringList("disabled-worlds");
        return new ExplorationSettings(c.getBoolean("discover.biomes", true), c.getBoolean("discover.caves", true), c.getInt("discover.cave-depth", 0),
                c.getBoolean("discover.structures", true), ignored, new HashSet<>(disabled), Math.max(10, c.getInt("check-interval-ticks", 40)),
                Math.max(1, c.getInt("min-move-blocks", 4)), c.getBoolean("announce.enabled", true), c.getString("announce.sound", "success"),
                c.getBoolean("relics.broadcast", true), Math.max(0, c.getInt("relics.shimmer-radius", 12)), Math.max(2, c.getInt("treasure.radius", 6)));
    }
}
