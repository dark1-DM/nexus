package dev.nexus.menus.config;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.NexusMenus;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** One place to start: settings, presets, rolling back the last preset and GUI Studio. */
public final class ControlCenterMenu extends Menu {

    private final NexusMenus plugin;
    private final MenuTemplate template;

    public ControlCenterMenu(NexusMenus plugin) {
        this(plugin, MenuTemplate.from(plugin.menusConfig().getSection("menus.control-center")));
    }

    private ControlCenterMenu(NexusMenus plugin, MenuTemplate template) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        if (permission() == null) {
            permission(ConfigEditor.PERMISSION);
        }
    }

    @Override
    protected void render() {
        PresetService presets = plugin.presets();
        String last = presets.lastApplied().orElse(null);
        Placeholders ph = Placeholders.create().add("plugins", plugin.configEditor().plugins().size())
                .add("presets", presets.all().size())
                .add("last", last == null ? plugin.messages().text("config.nothing-applied", "", null) : last);
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("open-config", click -> new ConfigPluginsMenu(plugin).parent(this).open(click.player()));
        actions.put("open-presets", click -> new PresetsMenu(plugin).parent(this).open(click.player()));
        if (last != null) {
            actions.put("rollback", click -> ConfirmMenu.builder(plugin)
                    .question(plugin.messages().text("config.rollback-confirm", "", null)).placeholders(ph).parent(this)
                    .onConfirm(p -> rollback(p)).open(click.player()));
        }
        template.apply(this, ph, actions);
    }

    private void rollback(Player p) {
        PresetService.Result result = plugin.presets().rollback(p);
        Placeholders ph = Placeholders.create().add("count", result.changed()).add("reason", String.valueOf(result.firstError()));
        plugin.messages().send(p, result.failed() > 0 || result.changed() == 0 && result.firstError() != null
                ? "config.rollback-partial" : "config.rollback-done", ph);
    }
}
