package dev.nexus.origins;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.ItemParser;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Origin-only crafting recipes from recipes.yml. Recipes are registered with the server (so they show in the recipe
 * book of players who may use them); crafting one is blocked unless the player's origin lists the recipe.
 * <pre>
 * recipes:
 *   elven_bread:
 *     result: { material: BREAD, amount: 4, name: "&lt;#5CE1A0&gt;Lembas" }
 *     shape: ["WWW", " S "]
 *     ingredients: { W: WHEAT, S: SUGAR }
 *   quick_torch:
 *     result: { material: TORCH, amount: 8 }
 *     shapeless: [COAL, STICK, STICK]
 * </pre>
 */
public final class OriginRecipes implements Listener {

    private final NexusOrigins plugin;
    private final Map<NamespacedKey, String> keys = new HashMap<>();

    public OriginRecipes(NexusOrigins plugin) {
        this.plugin = plugin;
    }

    /** (Re)registers every recipe from recipes.yml. */
    public void load(ConfigFile file) {
        unload();
        ConfigurationSection root = file.getSection("recipes");
        if (root == null) {
            return;
        }
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            String where = "recipes.yml recipes." + id;
            if (s == null) {
                continue;
            }
            String rid = id.toLowerCase(Locale.ROOT);
            if (!OriginCatalog.ID.matcher(rid).matches()) {
                plugin.getLogger().warning(where + ": ids may only use a-z, 0-9, _ and -; skipped.");
                continue;
            }
            ConfigurationSection res = s.getConfigurationSection("result");
            ItemStack result = res == null ? null : ItemParser.parse(res, null);
            if (result == null || result.getType().isAir()) {
                plugin.getLogger().warning(where + ".result: missing or unknown item; skipped.");
                continue;
            }
            NamespacedKey key = new NamespacedKey(plugin, "origin_" + rid);
            Recipe recipe = s.isList("shapeless") ? shapeless(key, result, s.getStringList("shapeless"), where)
                    : shaped(key, result, s, where);
            if (recipe == null) {
                continue;
            }
            try {
                if (plugin.getServer().addRecipe(recipe)) {
                    keys.put(key, rid);
                }
            } catch (IllegalStateException e) {
                plugin.getLogger().warning(where + ": " + e.getMessage());
            }
        }
    }

    private Recipe shapeless(NamespacedKey key, ItemStack result, List<String> items, String where) {
        if (items.isEmpty() || items.size() > 9) {
            plugin.getLogger().warning(where + ".shapeless: 1 to 9 ingredients; skipped.");
            return null;
        }
        ShapelessRecipe r = new ShapelessRecipe(key, result);
        for (String name : items) {
            Material m = ItemParser.parseMaterial(name);
            if (m == null || !m.isItem()) {
                plugin.getLogger().warning(where + ".shapeless: unknown item '" + name + "'; skipped.");
                return null;
            }
            r.addIngredient(m);
        }
        return r;
    }

    private Recipe shaped(NamespacedKey key, ItemStack result, ConfigurationSection s, String where) {
        List<String> shape = s.getStringList("shape");
        ConfigurationSection ing = s.getConfigurationSection("ingredients");
        if (shape.isEmpty() || shape.size() > 3 || ing == null || shape.stream().anyMatch(r -> r.isEmpty() || r.length() > 3)) {
            plugin.getLogger().warning(where + ": needs 'shape' (1-3 rows of 1-3 characters) and 'ingredients', or 'shapeless'; skipped.");
            return null;
        }
        ShapedRecipe r = new ShapedRecipe(key, result);
        r.shape(shape.toArray(String[]::new));
        Set<Character> used = new java.util.HashSet<>();
        shape.forEach(row -> row.chars().forEach(c -> {
            if (c != ' ') {
                used.add((char) c);
            }
        }));
        for (char c : used) {
            Material m = ItemParser.parseMaterial(ing.getString(String.valueOf(c), ""));
            if (m == null || !m.isItem()) {
                plugin.getLogger().warning(where + ".ingredients." + c + ": unknown item; skipped.");
                return null;
            }
            r.setIngredient(c, m);
        }
        return r;
    }

    public void unload() {
        for (NamespacedKey key : keys.keySet()) {
            plugin.getServer().removeRecipe(key);
        }
        keys.clear();
    }

    /** Recipe ids registered now. */
    public List<String> ids() {
        return new ArrayList<>(keys.values());
    }

    /** Lets players see the recipes of their origin in the recipe book (and hides the others). */
    public void updateBook(Player player) {
        Origin origin = plugin.origins().origin(player.getUniqueId());
        for (Map.Entry<NamespacedKey, String> e : keys.entrySet()) {
            if (origin != null && origin.recipes().contains(e.getValue())) {
                player.discoverRecipe(e.getKey());
            } else {
                player.undiscoverRecipe(e.getKey());
            }
        }
    }

    public boolean allowed(Player player, Recipe recipe) {
        if (!(recipe instanceof org.bukkit.Keyed keyed)) {
            return true;
        }
        String id = keys.get(keyed.getKey());
        if (id == null) {
            return true;
        }
        Origin origin = plugin.origins().origin(player.getUniqueId());
        return origin != null && origin.recipes().contains(id);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepare(PrepareItemCraftEvent event) {
        if (event.getRecipe() != null && event.getView().getPlayer() instanceof Player p && !allowed(p, event.getRecipe())) {
            event.getInventory().setResult(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (event.getWhoClicked() instanceof Player p && !allowed(p, event.getRecipe())) {
            event.setCancelled(true);
        }
    }
}
