package dev.nexus.hub.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.hub.NexusHub;
import dev.nexus.hub.catalog.Category;
import dev.nexus.hub.catalog.GuideEntry;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** The main menu: one button per category that has at least one plugin the viewer may use. */
public final class HubMenu extends PaginatedMenu {

    private final NexusHub plugin;
    private final MenuTemplate template;

    public HubMenu(NexusHub plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("hub")));
    }

    private HubMenu(NexusHub plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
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
        if (viewer == null) {
            return out;
        }
        for (Category category : plugin.catalog().categories()) {
            List<GuideEntry> visible = plugin.visible(viewer, category.id());
            if (visible.isEmpty()) {
                continue;
            }
            Placeholders ph = Placeholders.create().add("category", category.name())
                    .add("description", category.description()).add("count", visible.size())
                    .add("plural", plugin.messages().text(visible.size() == 1 ? "plural-one" : "plural-many", "plugins", viewer));
            out.add(MenuItem.of(ItemBuilder.retype(template.item("category-item", ph), category.icon()),
                    click -> new ListMenu(plugin, category).parent(this).open(click.player())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        Player viewer = viewer();
        int available = viewer == null ? 0 : plugin.visible(viewer, null).size();
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "open-start", click -> new EntryMenu(plugin, plugin.catalog().gettingStarted()).parent(this).open(click.player()),
                "open-all", click -> new ListMenu(plugin, null).parent(this).open(click.player()),
                "open-staff", click -> plugin.catalog().entry("admin").ifPresent(entry -> plugin.open(click.player(), entry, this)));
        template.apply(this, Placeholders.of("available", available), actions);
    }

}
