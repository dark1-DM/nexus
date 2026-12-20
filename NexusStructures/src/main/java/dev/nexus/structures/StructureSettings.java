package dev.nexus.structures;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;

import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public record StructureSettings(int blocksPerTick, long maxVolume, int maxQueue, boolean refuseTileEntities, Set<Material> denied,
                                boolean journalNatural, boolean naturalEnabled, List<String> naturalWorlds, int naturalMinSpacing,
                                int naturalAttemptsPerMinute, int regenCheckTicks, int regenIdleRadius, int poiRadiusExtra,
                                String defaultTable, int previewSeconds) {

    public static StructureSettings from(ConfigFile c) {
        Set<Material> denied = EnumSet.noneOf(Material.class);
        for (String name : c.getStringList("denied-blocks")) {
            Material m = Material.matchMaterial(name.toUpperCase(Locale.ROOT));
            if (m != null) {
                denied.add(m);
            }
        }
        return new StructureSettings(Math.max(100, c.getInt("blocks-per-tick", 2500)), Math.max(1000, c.getLong("max-volume", 262144)),
                Math.max(1, c.getInt("max-queue", 64)), c.getBoolean("refuse-over-tile-entities", true), denied,
                c.getBoolean("journal.natural", true), c.getBoolean("natural.enabled", true), c.getStringList("natural.worlds"),
                Math.max(0, c.getInt("natural.min-spacing", 96)), Math.max(1, c.getInt("natural.max-per-minute", 6)),
                Math.max(20, c.getInt("regen.check-seconds", 60) * 20), Math.max(8, c.getInt("regen.idle-radius", 48)),
                Math.max(0, c.getInt("poi.structure-radius-extra", 12)), c.getString("loot.default-table", "structures-common"),
                Math.max(3, c.getInt("preview.seconds", 20)));
    }
}
