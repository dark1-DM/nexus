package dev.nexus.exploration.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.exploration.Catalog;
import dev.nexus.exploration.ExplorationService;
import dev.nexus.exploration.NexusExploration;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The entries of one codex page. What the player has not found is shown as three question marks, without its name. */
public final class PageMenu extends PaginatedMenu {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private final NexusExploration plugin;
    private final MenuTemplate template;
    private final Catalog.Page page;

    public PageMenu(NexusExploration plugin, String pageId) {
        this(plugin, plugin.service().catalog().page(pageId), MenuTemplate.from(plugin.menus().getSection("page")));
    }

    private PageMenu(NexusExploration plugin, Catalog.Page page, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create().parsed("name", page == null ? "" : page.name())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.page = page;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        Player viewer = viewer();
        if (viewer == null || page == null) {
            return out;
        }
        ExplorationService service = plugin.service();
        for (Catalog.Entry e : page.entries()) {
            var found = service.foundAt(viewer.getUniqueId(), e.key());
            if (found.isPresent()) {
                Placeholders ph = Placeholders.create().parsed("name", e.name()).parsed("description", e.description())
                        .add("when", DATE.format(Instant.ofEpochMilli(found.get().at()).atZone(ZoneId.systemDefault())));
                out.add(MenuItem.display(ItemBuilder.retype(template.item("found-item", ph), Material.LIME_DYE)));
            } else {
                out.add(MenuItem.display(ItemBuilder.retype(template.item("missing-item", Placeholders.create()), Material.GRAY_DYE)));
            }
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of());
    }
}
