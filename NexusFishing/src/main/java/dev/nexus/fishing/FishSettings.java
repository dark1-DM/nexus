package dev.nexus.fishing;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

public record FishSettings(boolean takeOverFishOnly, double weightFactor, double sellMultiplier, int minutesDefault, List<String> disabledWorlds,
                           Map<String, Hotspot> hotspots, boolean announceRecords) {

    public static FishSettings from(ConfigFile c) {
        Map<String, Hotspot> spots = new LinkedHashMap<>();
        ConfigurationSection h = c.getSection("hotspots");
        if (h != null) {
            for (String region : h.getKeys(false)) {
                ConfigurationSection s = h.getConfigurationSection(region);
                if (s != null) {
                    spots.put(region, new Hotspot(region, s.getDouble("luck", 0), s.getDouble("rare-boost", 1)));
                }
            }
        }
        return new FishSettings(c.getBoolean("catch.take-over-fish-only", true), Math.max(0.1, c.getDouble("catch.weight-factor", 1.0)),
                Math.max(0, c.getDouble("sell.multiplier", 1.0)), Math.max(1, c.getInt("tournament.default-minutes", 30)), c.getStringList("disabled-worlds"), spots,
                c.getBoolean("catch.announce-records", true));
    }

    public static Map<String, BaitDef> baits(ConfigurationSection root, Logger log) {
        Map<String, BaitDef> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            Material m = s == null ? null : Material.matchMaterial(s.getString("item", ""));
            if (m == null || !id.matches("[a-z0-9_]{1,32}")) {
                log.warning("Skipping bait " + id + ": bad id or item.");
                continue;
            }
            out.put(id, new BaitDef(id, s.getString("name", id), m, s.getDouble("luck", 0), s.getString("description", "")));
        }
        return out;
    }
}
