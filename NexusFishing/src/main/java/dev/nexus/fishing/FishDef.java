package dev.nexus.fishing;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.EntityType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.HashSet;
import java.util.logging.Logger;

/**
 * One possible catch. {@code lootTable} and {@code mob} make it a special catch: a NexusLoot table is rolled for the
 * player, or a mob is spawned at the hook. Fish with neither become an item with a size and a weight.
 */
public record FishDef(String id, String name, Material item, Rarity rarity, double weight, double minSize, double maxSize, double value,
                      Set<String> biomes, String water, String time, String weather, Set<String> seasons, int minDepth, Map<String, Double> baitBoost,
                      String lootTable, EntityType mob, String description) {

    public boolean special() {
        return lootTable != null || mob != null;
    }

    public static Map<String, FishDef> load(ConfigurationSection root, Logger log) {
        Map<String, FishDef> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) {
                continue;
            }
            if (!id.matches("[a-z0-9_]{1,32}")) {
                log.warning("Skipping fish " + id + ": use lower-case letters, digits and _ in the id.");
                continue;
            }
            Material item = Material.matchMaterial(s.getString("item", "COD"));
            if (item == null) {
                log.warning("Skipping fish " + id + ": unknown item " + s.getString("item"));
                continue;
            }
            EntityType mob = null;
            if (s.isString("mob")) {
                try {
                    mob = EntityType.valueOf(s.getString("mob", "").toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException e) {
                    log.warning("Skipping fish " + id + ": unknown mob " + s.getString("mob"));
                    continue;
                }
            }
            double min = Math.max(1, s.getDouble("size.min", 20));
            double max = Math.max(min, s.getDouble("size.max", min * 2));
            Map<String, Double> bait = new LinkedHashMap<>();
            ConfigurationSection b = s.getConfigurationSection("bait");
            if (b != null) {
                for (String k : b.getKeys(false)) {
                    bait.put(k, b.getDouble(k, 1));
                }
            }
            out.put(id, new FishDef(id, s.getString("name", id), item, Rarity.parse(s.getString("rarity", "common")), Math.max(0, s.getDouble("weight", 10)), min, max,
                    Math.max(0, s.getDouble("value", 0)), lower(s.getStringList("biomes")), s.getString("water", "any").toLowerCase(Locale.ROOT),
                    s.getString("time", "any").toLowerCase(Locale.ROOT), s.getString("weather", "any").toLowerCase(Locale.ROOT), lower(s.getStringList("seasons")),
                    Math.max(0, s.getInt("min-depth", 0)), bait, s.getString("loot-table", null), mob, s.getString("description", "")));
        }
        return out;
    }

    private static Set<String> lower(List<String> in) {
        Set<String> out = new HashSet<>();
        for (String x : in) {
            out.add(x.toLowerCase(Locale.ROOT));
        }
        return out;
    }
}
