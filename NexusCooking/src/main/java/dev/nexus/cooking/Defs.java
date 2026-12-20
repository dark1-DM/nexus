package dev.nexus.cooking;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/** Content records and their loaders: dishes, recipes, cookbooks and quality tiers. */
public final class Defs {

    private Defs() {
    }

    public record Buff(PotionEffectType type, int amplifier, int seconds) {
    }

    public record Dish(String id, String name, Material item, List<Buff> buffs, String description) {
    }

    public record Recipe(String id, String name, Station.Kind station, Map<String, Integer> ingredients, int seconds, String dish, int yield, Material tool, boolean hidden,
                         boolean feast) {
    }

    public record Cookbook(String id, String name, List<String> recipes) {
    }

    public record Quality(String id, String name, double buff) {
    }

    public static Map<String, Dish> dishes(ConfigurationSection root, Logger log) {
        Map<String, Dish> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            Material m = s == null ? null : Material.matchMaterial(s.getString("item", ""));
            if (m == null || !m.isEdible() || !id.matches("[a-z0-9_]{1,32}")) {
                log.warning("Skipping dish " + id + ": the item must be something you can eat.");
                continue;
            }
            List<Buff> buffs = new ArrayList<>();
            ConfigurationSection b = s.getConfigurationSection("buffs");
            if (b != null) {
                for (String k : b.getKeys(false)) {
                    ConfigurationSection bs = b.getConfigurationSection(k);
                    PotionEffectType t = bs == null ? null : PotionEffectType.getByKey(NamespacedKey.minecraft(bs.getString("type", k).toLowerCase(Locale.ROOT)));
                    if (t == null) {
                        log.warning("Dish " + id + ": unknown buff " + k);
                        continue;
                    }
                    buffs.add(new Buff(t, Math.max(0, Math.min(10, bs.getInt("amplifier", 0))), Math.max(5, bs.getInt("seconds", 120))));
                }
            }
            out.put(id, new Dish(id, s.getString("name", id), m, buffs, s.getString("description", "")));
        }
        return out;
    }

    public static Map<String, Recipe> recipes(ConfigurationSection root, Map<String, Dish> dishes, Logger log) {
        Map<String, Recipe> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null || !id.matches("[a-z0-9_]{1,32}")) {
                continue;
            }
            Station.Kind kind;
            try {
                kind = Station.Kind.valueOf(s.getString("station", "pot").toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                log.warning("Recipe " + id + ": unknown station " + s.getString("station"));
                continue;
            }
            String dish = s.getString("dish", id);
            if (!dishes.containsKey(dish)) {
                log.warning("Recipe " + id + " makes unknown dish " + dish);
                continue;
            }
            Map<String, Integer> ing = new LinkedHashMap<>();
            ConfigurationSection is = s.getConfigurationSection("ingredients");
            if (is != null) {
                for (String ref : is.getKeys(false)) {
                    ing.put(ref.replace('/', ':'), Math.max(1, is.getInt(ref, 1)));
                }
            }
            if (ing.isEmpty()) {
                log.warning("Recipe " + id + " has no ingredients and is ignored.");
                continue;
            }
            Material tool = s.isString("tool") ? Material.matchMaterial(s.getString("tool", "")) : null;
            out.put(id, new Recipe(id, s.getString("name", id), kind, ing, Math.max(3, s.getInt("seconds", 60)), dish, Math.max(1, s.getInt("yield", 1)), tool, s.getBoolean("hidden", false),
                    s.getBoolean("feast", false)));
        }
        return out;
    }

    public static Map<String, Cookbook> cookbooks(ConfigurationSection root) {
        Map<String, Cookbook> out = new LinkedHashMap<>();
        if (root != null) {
            for (String id : root.getKeys(false)) {
                ConfigurationSection s = root.getConfigurationSection(id);
                if (s != null && id.matches("[a-z0-9_]{1,32}")) {
                    out.put(id, new Cookbook(id, s.getString("name", id), s.getStringList("recipes")));
                }
            }
        }
        return out;
    }

    public static List<Quality> qualities(ConfigurationSection root) {
        List<Quality> out = new ArrayList<>();
        if (root != null) {
            for (String id : root.getKeys(false)) {
                ConfigurationSection s = root.getConfigurationSection(id);
                if (s != null) {
                    out.add(new Quality(id, s.getString("name", id), Math.max(0.1, s.getDouble("buff", 1.0))));
                }
            }
        }
        if (out.isEmpty()) {
            out.add(new Quality("plain", "Plain", 1.0));
        }
        return out;
    }
}
