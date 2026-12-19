package dev.nexus.menus.studio;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.NexusMenus;
import dev.nexus.menus.PaginatedMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Second step: the editable menus of one plugin. */
public final class StudioMenusMenu extends PaginatedMenu {

    private final NexusMenus plugin;
    private final String pluginName;
    private final MenuTemplate template;

    public StudioMenusMenu(NexusMenus plugin, String pluginName) {
        this(plugin, pluginName, MenuTemplate.from(plugin.menusConfig().getSection("menus.studio-menus")));
    }

    private StudioMenusMenu(NexusMenus plugin, String pluginName, MenuTemplate template) {
        super(plugin, template.title(Placeholders.of("plugin", pluginName)), template.rows());
        this.plugin = plugin;
        this.pluginName = pluginName;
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
        for (MenuRegistry.Entry entry : plugin.studioRegistry().entries(pluginName)) {
            boolean custom = plugin.studioStore().isCustomized(entry.plugin(), entry.path());
            int rows = MenuTemplate.preview(entry.section(), MenuCustomization.EMPTY).rows();
            Placeholders ph = Placeholders.create().add("label", entry.label()).add("path", entry.path())
                    .add("rows", rows)
                    .parsed("status", plugin.messages().text(custom ? "studio.status-custom" : "studio.status-default", "", null));
            var stack = dev.nexus.core.item.ItemBuilder.from(template.item("menu-item", ph)).glow(custom).build();
            out.add(MenuItem.of(stack, click -> StudioEditorMenu.open(plugin, click.player(), entry, this)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("plugin", pluginName), Map.of());
    }
}
