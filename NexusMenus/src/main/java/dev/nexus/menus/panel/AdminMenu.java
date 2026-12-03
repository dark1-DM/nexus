package dev.nexus.menus.panel;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.menus.NexusMenus;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.integration.IntegrationService;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The Nexus admin panel ({@code /nexus menu}): status overview, installed modules, reload and debug toggle.
 */
public final class AdminMenu extends Menu {

    private final NexusMenus plugin;
    private final NexusAPI core;
    private final MenuTemplate template;

    public AdminMenu(NexusMenus plugin) {
        this(plugin, MenuTemplate.from(plugin.menusConfig().getSection("menus.admin")));
    }

    private AdminMenu(NexusMenus plugin, MenuTemplate template) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.core = Nexus.api();
        this.template = template;
        template.configure(this);
        if (permission() == null) {
            permission(core.permissions().resolve("nexus.command.menu"));
        }
    }

    @Override
    protected void render() {
        String on = plugin.menusConfig().getString("status.on", "<green>enabled");
        String off = plugin.menusConfig().getString("status.off", "<red>disabled");
        Map<String, Boolean> status = core.integrations().status();
        Placeholders ph = Placeholders.create()
                .add("version", core.version())
                .add("storage", core.database().type().name())
                .add("economy", core.economy().providerName())
                .add("modules", core.modules().all().size())
                .add("online", plugin.getServer().getOnlinePlayers().size())
                .parsed("debug", core.logger().isDebug() ? on : off)
                .parsed("vault", status.getOrDefault(IntegrationService.VAULT, false) ? on : off)
                .parsed("placeholderapi", status.getOrDefault(IntegrationService.PLACEHOLDER_API, false) ? on : off)
                .parsed("luckperms", status.getOrDefault(IntegrationService.LUCKPERMS, false) ? on : off)
                .parsed("floodgate", status.getOrDefault(IntegrationService.FLOODGATE, false) ? on : off)
                .parsed("geyser", status.getOrDefault(IntegrationService.GEYSER, false) ? on : off);
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "open-modules", click -> new ModulesMenu(plugin).parent(this).open(click.player()),
                "reload-all", this::confirmReload,
                "toggle-debug", click -> {
                    if (!requirePermission(click.player(), "nexus.command.debug")) {
                        return;
                    }
                    core.logger().setDebug(!core.logger().isDebug());
                    core.coreMessages().send(click.player(),
                            core.logger().isDebug() ? "command.debug.enabled" : "command.debug.disabled");
                    refresh();
                });
        template.apply(this, ph, actions);
    }

    private void confirmReload(MenuClick click) {
        Player player = click.player();
        if (!requirePermission(player, "nexus.command.reload")) {
            return;
        }
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("gui.confirm-reload-all", "Reload all Nexus plugins?"))
                .parent(this)
                .onConfirm(p -> {
                    long start = System.nanoTime();
                    List<String> failed = core.reloadAll();
                    long ms = (System.nanoTime() - start) / 1_000_000;
                    if (failed.isEmpty()) {
                        core.coreMessages().send(p, "command.reload.success", Placeholders.of("ms", ms));
                    } else {
                        core.coreMessages().send(p, "command.reload.partial",
                                Placeholders.of("ms", ms, "failed", String.join(", ", failed)));
                    }
                    new AdminMenu(plugin).open(p);
                })
                .open(player);
    }

    boolean requirePermission(Player player, String node) {
        if (core.permissions().has(player, node)) {
            return true;
        }
        core.coreMessages().send(player, "general.no-permission");
        core.sounds().play(player, "error");
        return false;
    }
}
