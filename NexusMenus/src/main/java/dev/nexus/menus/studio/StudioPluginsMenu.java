package dev.nexus.menus.studio;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.NexusMenus;
import dev.nexus.menus.PaginatedMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** First step of GUI Studio: every plugin that has editable menus. */
public final class StudioPluginsMenu extends PaginatedMenu {

    private final NexusMenus plugin;
    private final MenuTemplate template;

    public StudioPluginsMenu(NexusMenus plugin) {
        this(plugin, MenuTemplate.from(plugin.menusConfig().getSection("menus.studio-plugins")));
    }

    private StudioPluginsMenu(NexusMenus plugin, MenuTemplate template) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        if (permission() == null) {
            permission("nexus.menus.studio");
        }
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        List<MenuRegistry.Entry> all = plugin.studioRegistry().entries();
        for (String name : plugin.studioRegistry().plugins()) {
            List<MenuRegistry.Entry> menus = all.stream().filter(e -> e.plugin().equals(name)).toList();
            long custom = menus.stream().filter(e -> plugin.studioStore().isCustomized(e.plugin(), e.path())).count();
            Placeholders ph = Placeholders.create().add("plugin", name).add("menus", menus.size()).add("custom", custom);
            out.add(MenuItem.of(template.item("plugin-item", ph), click ->
                    new StudioMenusMenu(plugin, name).parent(this).open(click.player())));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
