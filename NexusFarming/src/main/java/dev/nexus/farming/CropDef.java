package dev.nexus.farming;

import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.LinkedHashMap;

/** One crop from crops.yml. The block is fixed by the seed material because the seed is what the player places. */
public record CropDef(String id, String name, Material seed, Material block, Material produce, double growthMinutes, int minYield, int maxYield,
                      Set<String> seasons, int minLight, boolean needsWater, double sellValue, String description) {

    private static final Map<Material, Material> BLOCK_OF_SEED = Map.of(
            Material.WHEAT_SEEDS, Material.WHEAT,
            Material.CARROT, Material.CARROTS,
            Material.POTATO, Material.POTATOES,
            Material.BEETROOT_SEEDS, Material.BEETROOTS,
            Material.NETHER_WART, Material.NETHER_WART,
            Material.SWEET_BERRIES, Material.SWEET_BERRY_BUSH,
            Material.TORCHFLOWER_SEEDS, Material.TORCHFLOWER_CROP,
            Material.PITCHER_POD, Material.PITCHER_CROP);

    public static Map<Material, Material> seedBlocks() {
        return BLOCK_OF_SEED;
    }

    public boolean inSeason(String season) {
        return seasons.isEmpty() || season == null || seasons.contains(season);
    }

    public static Map<String, CropDef> load(ConfigurationSection root, Logger log) {
        Map<String, CropDef> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) {
                continue;
            }
            if (!id.matches("[a-z0-9_]{1,32}")) {
                log.warning("Skipping crop " + id + ": use lower-case letters, digits and _ in the id.");
                continue;
            }
            Material seed = Material.matchMaterial(s.getString("seed", ""));
            Material block = seed == null ? null : BLOCK_OF_SEED.get(seed);
            Material produce = Material.matchMaterial(s.getString("produce", ""));
            if (block == null || produce == null) {
                log.warning("Skipping crop " + id + ": seed must be one of " + BLOCK_OF_SEED.keySet() + " and produce a real material.");
                continue;
            }
            int min = Math.max(1, s.getInt("yield.min", 1));
            int max = Math.max(min, s.getInt("yield.max", min));
            Set<String> seasons = new HashSet<>();
            for (String x : s.getStringList("seasons")) {
                seasons.add(x.toLowerCase(Locale.ROOT));
            }
            out.put(id, new CropDef(id, s.getString("name", id), seed, block, produce, Math.max(0.05, s.getDouble("growth-minutes", 30)), min, max, seasons,
                    Math.max(0, Math.min(15, s.getInt("min-light", 9))), s.getBoolean("needs-water", true), Math.max(0, s.getDouble("sell-value", 0)),
                    s.getString("description", "")));
        }
        return out;
    }

    public static List<String> ids(Map<String, CropDef> defs) {
        return new ArrayList<>(defs.keySet());
    }
}
