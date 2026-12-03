package dev.nexus.menus.panel;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.menus.NexusMenus;
import dev.nexus.core.api.NexusModule;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Lists installed Nexus modules; clicking one asks to reload it. */
public final class ModulesMenu extends PaginatedMenu {

    private final NexusMenus plugin;
    private final NexusAPI core;
    private final MenuTemplate template;

    public ModulesMenu(NexusMenus plugin) {
        this(plugin, MenuTemplate.from(plugin.menusConfig().getSection("menus.modules")));
    }

    private ModulesMenu(NexusMenus plugin, MenuTemplate template) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.core = Nexus.api();
        this.template = template;
        template.configure(this);
        if (permission() == null) {
            permission(core.permissions().resolve("nexus.command.modules"));
        }
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (NexusModule module : core.modules().all()) {
            Placeholders ph = Placeholders.of("name", module.name(), "id", module.id(), "version", module.version());
            out.add(MenuItem.of(template.item("module-item", ph), click -> {
                if (!core.permissions().has(click.player(), "nexus.command.reload")) {
                    core.coreMessages().send(click.player(), "general.no-permission");
                    core.sounds().play(click.player(), "error");
                    return;
                }
                ConfirmMenu.builder(plugin)
                        .question(plugin.messages().file().getString("gui.confirm-reload-module", "Reload <module>?"))
                        .placeholders(Placeholders.of("module", module.name()))
                        .parent(this)
                        .onConfirm(p -> {
                            long start = System.nanoTime();
                            boolean ok = core.modules().reload(module);
                            core.coreMessages().send(p, ok ? "command.reload.module-success" : "command.reload.module-failed",
                                    Placeholders.of("module", module.name(), "ms", (System.nanoTime() - start) / 1_000_000));
                            open(p);
                        })
                        .open(click.player());
            }));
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
