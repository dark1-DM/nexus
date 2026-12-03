package dev.nexus.admin.menu;

import dev.nexus.admin.NexusAdmin;
import dev.nexus.core.integration.IntegrationInfo;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Every integration NexusCore knows: active, disabled in config, too old or missing. */
public final class IntegrationsMenu extends PaginatedMenu {

    private final NexusAdmin plugin;
    private final MenuTemplate template;

    public IntegrationsMenu(NexusAdmin plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("menus.integrations")));
    }

    private IntegrationsMenu(NexusAdmin plugin, MenuTemplate template) {
        super(plugin, template.title(null), template.rows());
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
        for (IntegrationInfo i : plugin.nexus().integrations().details()) {
            String color = template.section().getString("state-colors." + i.state().name(), "<gray>");
            Placeholders ph = Placeholders.create().add("name", i.name()).add("state", i.state().name().toLowerCase())
                    .parsed("state-color", color).add("plugin", i.pluginName())
                    .add("version", i.version() == null ? "" : i.version())
                    .add("min-version", i.minVersion() == null || i.minVersion().isEmpty() ? "-" : i.minVersion())
                    .add("mode", i.mode() == null ? "-" : i.mode()).add("purpose", i.purpose() == null ? "" : i.purpose());
            out.add(MenuItem.display(template.item("integration-item", ph)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
