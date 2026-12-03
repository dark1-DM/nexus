package dev.nexus.warps.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.warps.NexusWarps;
import dev.nexus.warps.WarpCategory;
import dev.nexus.warps.WarpFilter;
import dev.nexus.warps.WarpResult;
import dev.nexus.warps.WarpSort;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Warp categories. Browsing: click a category to see its warps. Picking ({@code warpName} set): click a category
 * to move that warp into it, then return to the warp's options.
 */
public final class CategoriesMenu extends PaginatedMenu {

    private final NexusWarps plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final String warpName;

    public CategoriesMenu(NexusWarps plugin, Player viewer, String warpName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("categories")), viewer, warpName);
    }

    private CategoriesMenu(NexusWarps plugin, MenuTemplate template, Player viewer, String warpName) {
        super(plugin, template.title(Placeholders.of("warp", warpName == null ? "" : warpName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.warpName = warpName;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<WarpCategory> list = warpName == null ? plugin.warps().categories(viewer) : plugin.warps().assignable(viewer);
        WarpSort sort = WarpSort.parse(plugin.settingsFile().getString("menu.default-sort", "name"), WarpSort.NAME);
        List<MenuItem> out = new ArrayList<>();
        for (WarpCategory c : list) {
            int count = plugin.warps().visible(viewer, WarpFilter.ALL, sort, c.id()).size();
            Placeholders ph = Placeholders.create().parsed("category_name", c.name()).add("category", c.id())
                    .add("description", c.description()).add("count", count);
            var stack = ItemBuilder.retype(template.item(warpName == null ? "category-item" : "pick-item", ph), c.icon());
            out.add(MenuItem.of(stack, click -> {
                if (warpName == null) {
                    new WarpsMenu(plugin, click.player(), WarpFilter.ALL, c.id()).parent(this).open(click.player());
                    return;
                }
                WarpResult r = plugin.warps().setCategory(click.player(), warpName, c.id());
                plugin.warps().report(click.player(), r, warpName, c.id());
                back(click.player());
            }));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("warp", warpName == null ? "" : warpName), Map.of());
    }
}
