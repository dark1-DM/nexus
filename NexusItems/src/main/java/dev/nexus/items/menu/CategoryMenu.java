package dev.nexus.items.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.items.CustomItem;
import dev.nexus.items.ItemCategory;
import dev.nexus.items.ItemRecipes;
import dev.nexus.items.NexusItems;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * The items of one category, sorted by rarity. Click: the recipe (when there is one). Admins with
 * {@code nexusitems.admin.give}: shift-click gets one (shift-right: a stack).
 */
public final class CategoryMenu extends PaginatedMenu {

    private final NexusItems plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final ItemCategory category;

    public CategoryMenu(NexusItems plugin, Player viewer, ItemCategory category) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("category")), viewer, category);
    }

    private CategoryMenu(NexusItems plugin, MenuTemplate template, Player viewer, ItemCategory category) {
        super(plugin, template.title(Placeholders.create().parsed("category", category.name())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.category = category;
        template.configure(this);
        permission("nexusitems.browse");
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        boolean admin = plugin.nexus().permissions().has(viewer, "nexusitems.admin.give");
        List<CustomItem> list = new ArrayList<>(plugin.catalog().inCategory(category.id()));
        list.sort(Comparator.comparingInt((CustomItem i) -> i.rarity().order()).thenComparing(CustomItem::id));
        for (CustomItem item : list) {
            boolean recipe = plugin.getServer().getRecipe(ItemRecipes.key(plugin, item.id())) != null;
            ItemStack shown = plugin.factory().create(item, 1);
            List<String> extra = new ArrayList<>(template.section().getStringList("item-lore"));
            if (recipe) {
                extra.addAll(template.section().getStringList("item-lore-recipe"));
            }
            if (admin) {
                extra.addAll(template.section().getStringList("item-lore-admin"));
            }
            Placeholders ph = Placeholders.create().add("id", item.id()).parsed("rarity", item.rarity().name());
            out.add(MenuItem.of(ItemBuilder.from(shown).addLore(extra, ph).build(), MenuItem.clicksIf(admin, c -> {
                if (admin && c.isShift()) {
                    ItemStack give = plugin.factory().create(item, 1);
                    int amount = c.isRight() ? give.getMaxStackSize() : 1;
                    plugin.items().give(viewer, give, amount);
                    plugin.messages().send(viewer, "give.self", Placeholders.create().parsed("item", item.name()).add("amount", amount));
                    return;
                }
                if (recipe) {
                    new RecipeMenu(plugin, viewer, item).parent(this).open(viewer);
                }
            }, ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create().parsed("category", category.name()), Map.of());
    }
}
