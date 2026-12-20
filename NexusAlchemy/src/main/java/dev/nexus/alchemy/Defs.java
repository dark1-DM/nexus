package dev.nexus.alchemy;

import org.bukkit.Color;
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

/** Content records and their loaders: potions, recipes, ingredients and quality tiers. */
public final class Defs {

    private Defs() {
    }

    public record Effect(PotionEffectType type, int amplifier, int seconds, double chance) {
    }

    public record Aging(int minutes, int bonusRanks) {
    }

    public record PotionDef(String id, String name, Color color, List<Effect> effects, List<Effect> sides, int doses, int sickness, Aging aging, String description) {
    }

    public record RecipeDef(String id, String name, Map<String, Integer> ingredients, int seconds, String potion, int flasks, boolean hidden) {
        public int totalItems() {
            return ingredients.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    public record IngredientDef(String id, String name, Material item) {
    }

    public record Quality(String id, String name, double duration, double sideChance) {
    }

    private static PotionEffectType type(String name) {
        return PotionEffectType.getByKey(NamespacedKey.minecraft(name.toLowerCase(Locale.ROOT)));
    }

    private static List<Effect> effects(ConfigurationSection list, Logger log, String owner, boolean chance) {
        List<Effect> out = new ArrayList<>();
        if (list == null) {
            return out;
        }
        for (String k : list.getKeys(false)) {
            ConfigurationSection s = list.getConfigurationSection(k);
            PotionEffectType t = s == null ? null : type(s.getString("type", k));
            if (t == null) {
                log.warning("Potion " + owner + ": unknown effect " + k);
                continue;
            }
            out.add(new Effect(t, Math.max(0, Math.min(255, s.getInt("amplifier", 0))), Math.max(1, s.getInt("seconds", 30)), chance ? Math.max(0, Math.min(1, s.getDouble("chance", 0.2))) : 1.0));
        }
        return out;
    }

    public static Map<String, PotionDef> potions(ConfigurationSection root, Logger log) {
        Map<String, PotionDef> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null || !id.matches("[a-z0-9_]{1,32}")) {
                continue;
            }
            Color color = Color.fromRGB(Math.max(0, Math.min(0xFFFFFF, Integer.parseInt(s.getString("color", "7F5AF0").replace("#", ""), 16))));
            Aging aging = s.isConfigurationSection("aging") ? new Aging(Math.max(1, s.getInt("aging.minutes", 30)), Math.max(1, s.getInt("aging.bonus-ranks", 1))) : null;
            List<Effect> eff = effects(s.getConfigurationSection("effects"), log, id, false);
            if (eff.isEmpty()) {
                log.warning("Potion " + id + " has no valid effects and is ignored.");
                continue;
            }
            out.put(id, new PotionDef(id, s.getString("name", id), color, eff, effects(s.getConfigurationSection("side-effects"), log, id, true),
                    Math.max(1, s.getInt("doses", 3)), Math.max(1, s.getInt("sickness", 1)), aging, s.getString("description", "")));
        }
        return out;
    }

    public static Map<String, RecipeDef> recipes(ConfigurationSection root, Map<String, PotionDef> potions, Logger log) {
        Map<String, RecipeDef> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null || !id.matches("[a-z0-9_]{1,32}")) {
                continue;
            }
            String potion = s.getString("potion", id);
            if (!potions.containsKey(potion)) {
                log.warning("Recipe " + id + " makes unknown potion " + potion);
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
            out.put(id, new RecipeDef(id, s.getString("name", id), ing, Math.max(5, s.getInt("seconds", 120)), potion, Math.max(1, s.getInt("flasks", 3)), s.getBoolean("hidden", false)));
        }
        return out;
    }

    public static Map<String, IngredientDef> ingredients(ConfigurationSection root, Logger log) {
        Map<String, IngredientDef> out = new LinkedHashMap<>();
        if (root == null) {
            return out;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            Material m = s == null ? null : Material.matchMaterial(s.getString("item", ""));
            if (m == null || !id.matches("[a-z0-9_]{1,32}")) {
                log.warning("Skipping ingredient " + id);
                continue;
            }
            out.put(id, new IngredientDef(id, s.getString("name", id), m));
        }
        return out;
    }

    public static List<Quality> qualities(ConfigurationSection root) {
        List<Quality> out = new ArrayList<>();
        if (root != null) {
            for (String id : root.getKeys(false)) {
                ConfigurationSection s = root.getConfigurationSection(id);
                if (s != null) {
                    out.add(new Quality(id, s.getString("name", id), Math.max(0.1, s.getDouble("duration", 1.0)), Math.max(0, s.getDouble("side-chance", 1.0))));
                }
            }
        }
        if (out.isEmpty()) {
            out.add(new Quality("normal", "Normal", 1.0, 1.0));
        }
        return out;
    }
}
