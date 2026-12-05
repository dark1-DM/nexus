package dev.nexus.items;

import dev.nexus.core.item.ItemParser;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.inventory.FurnaceRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Crafting and smelting recipes of custom items ({@code recipe:} of an item in items.yml). Ingredients are materials or
 * custom items ({@code nexus:ruby}, {@code itemsadder:ns:id}, ...). A recipe with a {@code permission} only crafts for
 * players who have it.
 * <pre>
 * recipe:
 *   type: shaped            # shaped | shapeless | furnace
 *   shape: [" R ", " R ", " S "]
 *   ingredients: { R: "nexus:ruby", S: STICK }   # shapeless: a list; furnace: input: IRON_INGOT
 *   amount: 1
 *   permission: ""
 *   experience: 0.5          # furnace
 *   cook-seconds: 10         # furnace
 * </pre>
 */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class ItemRecipes implements Listener {

    private final NexusItems plugin;
    private final Map<NamespacedKey, String> permissions = new LinkedHashMap<>();
    private final List<NamespacedKey> keys = new ArrayList<>();

    public ItemRecipes(NexusItems plugin) {
        this.plugin = plugin;
    }

    public static NamespacedKey key(NexusItems plugin, String itemId) {
        return new NamespacedKey(plugin, "item_" + itemId);
    }

    /** Registers the recipes of all items (after removing the old ones). Returns how many were registered. */
    public int load() {
        unload();
        int n = 0;
        for (CustomItem item : plugin.catalog().all()) {
            ConfigurationSection s = plugin.itemsFile().getSection("items." + item.id() + ".recipe");
            if (s == null) {
                continue;
            }
            String where = "items.yml items." + item.id() + ".recipe";
            Recipe recipe = build(item, s, where);
            if (recipe == null) {
                continue;
            }
            if (plugin.getServer().addRecipe(recipe)) {
                NamespacedKey key = ((Keyed) recipe).getKey();
                keys.add(key);
                String perm = s.getString("permission", "");
                if (!perm.isBlank()) {
                    permissions.put(key, perm);
                }
                n++;
            } else {
                plugin.getLogger().warning(where + ": the server refused the recipe.");
            }
        }
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            discover(p);
        }
        return n;
    }

    private Recipe build(CustomItem item, ConfigurationSection s, String where) {
        ItemStack result = plugin.factory().create(item, Math.max(1, s.getInt("amount", 1)));
        result.setAmount(Math.max(1, Math.min(result.getMaxStackSize(), s.getInt("amount", 1))));
        NamespacedKey key = key(plugin, item.id());
        String type = s.getString("type", "shaped").toLowerCase(Locale.ROOT);
        switch (type) {
            case "shaped" -> {
                List<String> shape = s.getStringList("shape");
                if (shape.isEmpty() || shape.size() > 3 || shape.stream().anyMatch(r -> r.isEmpty() || r.length() > 3)) {
                    plugin.getLogger().warning(where + ": 'shape' needs 1-3 rows of 1-3 characters; skipped.");
                    return null;
                }
                ShapedRecipe r = new ShapedRecipe(key, result);
                r.shape(shape.toArray(new String[0]));
                ConfigurationSection ing = s.getConfigurationSection("ingredients");
                for (String row : shape) {
                    for (char c : row.toCharArray()) {
                        if (c == ' ') {
                            continue;
                        }
                        String value = ing == null ? null : ing.getString(String.valueOf(c));
                        RecipeChoice choice = choice(value, where + ".ingredients." + c);
                        if (choice == null) {
                            return null;
                        }
                        r.setIngredient(c, choice);
                    }
                }
                r.setCategory(org.bukkit.inventory.recipe.CraftingBookCategory.MISC);
                return r;
            }
            case "shapeless" -> {
                List<String> list = s.getStringList("ingredients");
                if (list.isEmpty() || list.size() > 9) {
                    plugin.getLogger().warning(where + ": 'ingredients' needs 1-9 entries; skipped.");
                    return null;
                }
                ShapelessRecipe r = new ShapelessRecipe(key, result);
                for (String value : list) {
                    RecipeChoice choice = choice(value, where + ".ingredients");
                    if (choice == null) {
                        return null;
                    }
                    r.addIngredient(choice);
                }
                return r;
            }
            case "furnace" -> {
                RecipeChoice input = choice(s.getString("input"), where + ".input");
                if (input == null) {
                    return null;
                }
                return new FurnaceRecipe(key, result, input, (float) s.getDouble("experience", 0.1),
                        Math.max(1, (int) Math.round(s.getDouble("cook-seconds", 10) * 20)));
            }
            default -> {
                plugin.getLogger().warning(where + ": unknown type '" + type + "' (shaped, shapeless, furnace); skipped.");
                return null;
            }
        }
    }

    /** A material, or a custom item matched exactly; null (logged) when unknown or not available yet. */
    private RecipeChoice choice(String value, String where) {
        if (value == null || value.isBlank()) {
            plugin.getLogger().warning(where + ": missing ingredient; recipe skipped.");
            return null;
        }
        if (value.contains(":") && !value.toLowerCase(Locale.ROOT).startsWith("minecraft:")) {
            ItemStack custom = plugin.nexus().customItems().create(value.trim(), 1);
            if (custom == null) {
                plugin.getLogger().warning(where + ": custom item '" + value + "' is not available (unknown, or its plugin is"
                        + " missing or still loading; /nitems reload registers it later); recipe skipped.");
                return null;
            }
            return new RecipeChoice.ExactChoice(custom);
        }
        Material m = ItemParser.parseMaterial(value.replace("minecraft:", ""));
        if (m == null) {
            plugin.getLogger().warning(where + ": unknown material '" + value + "'; recipe skipped.");
            return null;
        }
        return new RecipeChoice.MaterialChoice(m);
    }

    public void unload() {
        for (NamespacedKey k : keys) {
            plugin.getServer().removeRecipe(k);
        }
        keys.clear();
        permissions.clear();
    }

    public List<NamespacedKey> keys() {
        return List.copyOf(keys);
    }

    public boolean allowed(HumanEntity player, Recipe recipe) {
        if (!(recipe instanceof Keyed k)) {
            return true;
        }
        String perm = permissions.get(k.getKey());
        return perm == null || plugin.nexus().permissions().has(player, perm);
    }

    /** Shows the recipes a player may craft in their recipe book. */
    public void discover(Player player) {
        List<NamespacedKey> show = new ArrayList<>();
        for (NamespacedKey k : keys) {
            String perm = permissions.get(k);
            if (perm == null || plugin.nexus().permissions().has(player, perm)) {
                show.add(k);
            }
        }
        if (!show.isEmpty()) {
            player.discoverRecipes(show);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepare(PrepareItemCraftEvent event) {
        Recipe recipe = event.getRecipe();
        if (recipe != null && !event.getViewers().isEmpty() && !allowed(event.getViewers().getFirst(), recipe)) {
            event.getInventory().setResult(null);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        if (!allowed(event.getWhoClicked(), event.getRecipe())) {
            event.setCancelled(true);
            if (event.getWhoClicked() instanceof Player p) {
                plugin.messages().send(p, "recipe.no-permission");
            }
        }
    }
}
