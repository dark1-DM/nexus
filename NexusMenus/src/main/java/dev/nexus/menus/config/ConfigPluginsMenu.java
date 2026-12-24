package dev.nexus.menus.config;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.NexusMenus;
import dev.nexus.menus.PaginatedMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** First step of Configuration Studio: the plugins that have editable settings. */
public final class ConfigPluginsMenu extends PaginatedMenu {

    private final NexusMenus plugin;
    private final MenuTemplate template;

    public ConfigPluginsMenu(NexusMenus plugin) {
        this(plugin, MenuTemplate.from(plugin.menusConfig().getSection("menus.config-plugins")));
    }

    private ConfigPluginsMenu(NexusMenus plugin, MenuTemplate template) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        if (permission() == null) {
            permission(ConfigEditor.PERMISSION);
        }
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        ConfigEditor editor = plugin.configEditor();
        for (String name : editor.plugins()) {
            long changed = editor.changedCount(name);
            Placeholders ph = Placeholders.create().add("plugin", name).add("settings", editor.settings(name).size())
                    .add("changed", changed);
            var stack = dev.nexus.core.item.ItemBuilder.from(template.item("plugin-item", ph)).glow(changed > 0).build();
            out.add(MenuItem.of(stack, click -> new ConfigSettingsMenu(plugin, name).parent(this).open(click.player())));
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
