package dev.nexus.items.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.items.ItemCategory;
import dev.nexus.items.NexusItems;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The item categories (only those with items). Click one to see its items. */
public final class BrowseMenu extends PaginatedMenu {

    private final NexusItems plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public BrowseMenu(NexusItems plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("browse")), viewer);
    }

    private BrowseMenu(NexusItems plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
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
        for (ItemCategory c : plugin.catalog().categories()) {
            int count = plugin.catalog().inCategory(c.id()).size();
            if (count == 0) {
                continue;
            }
            Placeholders ph = Placeholders.create().parsed("category", c.name()).add("items", count);
            out.add(MenuItem.of(ItemBuilder.retype(template.item("category-item", ph), c.icon()),
                    click -> new CategoryMenu(plugin, viewer, c).parent(this).open(viewer)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create().add("items", plugin.catalog().size()), Map.of());
    }
}
