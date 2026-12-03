package dev.nexus.admin.menu;

import dev.nexus.admin.NexusAdmin;
import dev.nexus.core.api.NexusModule;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Every Nexus plugin on the server, running or not; click a running one to reload it. */
public final class PluginsMenu extends PaginatedMenu {

    private final NexusAdmin plugin;
    private final MenuTemplate template;

    public PluginsMenu(NexusAdmin plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("menus.plugins")));
    }

    private PluginsMenu(NexusAdmin plugin, MenuTemplate template) {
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
        for (Plugin p : NexusAdmin.nexusPlugins()) {
            Optional<NexusModule> module = plugin.nexus().modules().all().stream()
                    .filter(m -> m.plugin() == p).findFirst();
            Placeholders ph = Placeholders.create().add("name", p.getName())
                    .add("version", p.getPluginMeta().getVersion())
                    .add("id", module.map(NexusModule::id).orElse(p.getName().equals("NexusCore") ? "core" : "-"));
            if (!p.isEnabled()) {
                out.add(MenuItem.display(template.item("disabled-item", ph)));
                continue;
            }
            out.add(MenuItem.of(template.item("running-item", ph), click -> {
                if (module.isEmpty() || !dev.nexus.admin.AdminActions.check(plugin, click.player(), "nexusadmin.plugins.reload")) {
                    return;
                }
                ConfirmMenu.builder(plugin)
                        .question(plugin.messages().file().getString("confirm.reload-module", "Reload <module>?"))
                        .placeholders(Placeholders.of("module", p.getName()))
                        .parent(this)
                        .onConfirm(viewer -> {
                            boolean ok = plugin.nexus().modules().reload(module.get());
                            plugin.nexus().audit().record(viewer, plugin, "admin.reload", p.getName(), ok ? "ok" : "failed");
                            plugin.messages().send(viewer, ok ? "module-reloaded" : "module-reload-failed",
                                    Placeholders.of("module", p.getName()));
                            open(viewer);
                        })
                        .open(click.player());
            }));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
