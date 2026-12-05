package dev.nexus.items.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.items.CustomItem;
import dev.nexus.items.ItemRecipes;
import dev.nexus.items.NexusItems;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;
import org.bukkit.inventory.CookingRecipe;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.inventory.ShapedRecipe;
import org.bukkit.inventory.ShapelessRecipe;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Shows how to make an item: the 3x3 grid ('g' slots, read left to right) or the furnace input ('f'), and the result ('R'). */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class RecipeMenu extends Menu {

    private final NexusItems plugin;
    private final MenuTemplate template;
    private final CustomItem item;

    public RecipeMenu(NexusItems plugin, Player viewer, CustomItem item) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("recipe")), item);
    }

    private RecipeMenu(NexusItems plugin, MenuTemplate template, CustomItem item) {
        super(plugin, template.title(Placeholders.create().parsed("item", item.name())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.item = item;
        template.configure(this);
        permission("nexusitems.browse");
    }

    @Override
    protected void render() {
        Recipe recipe = plugin.getServer().getRecipe(ItemRecipes.key(plugin, item.id()));
        String type = recipe instanceof CookingRecipe<?> ? plugin.messages().file().getString("recipe.type-furnace", "Furnace")
                : plugin.messages().file().getString("recipe.type-crafting", "Crafting table");
        template.apply(this, Placeholders.create().parsed("item", item.name()).parsed("type", type), Map.of());
        List<Integer> grid = template.slots('g');
        List<ItemStack> cells = new ArrayList<>();
        if (recipe instanceof ShapedRecipe shaped) {
            String[] shape = shaped.getShape();
            Map<Character, RecipeChoice> choices = shaped.getChoiceMap();
            for (int row = 0; row < 3; row++) {
                for (int col = 0; col < 3; col++) {
                    char c = row < shape.length && col < shape[row].length() ? shape[row].charAt(col) : ' ';
                    cells.add(c == ' ' ? null : show(choices.get(c)));
                }
            }
        } else if (recipe instanceof ShapelessRecipe shapeless) {
            for (RecipeChoice choice : shapeless.getChoiceList()) {
                cells.add(show(choice));
            }
        } else if (recipe instanceof CookingRecipe<?> cooking) {
            for (int f : template.slots('f')) {
                set(f, MenuItem.display(show(cooking.getInputChoice())));
            }
        }
        for (int i = 0; i < grid.size(); i++) {
            ItemStack cell = i < cells.size() ? cells.get(i) : null;
            set(grid.get(i), cell == null ? MenuItem.display(template.item("empty-cell", null)) : MenuItem.display(cell));
        }
        for (int r : template.slots('R')) {
            set(r, MenuItem.display(recipe == null ? plugin.factory().create(item, 1) : recipe.getResult()));
        }
    }

    private static ItemStack show(RecipeChoice choice) {
        if (choice instanceof RecipeChoice.ExactChoice exact) {
            return exact.getItemStack().clone();
        }
        if (choice instanceof RecipeChoice.MaterialChoice m) {
            return new ItemStack(m.getChoices().getFirst());
        }
        return null;
    }
}
