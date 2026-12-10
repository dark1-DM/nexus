package dev.nexus.pluginmanager.gui;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.pluginmanager.PluginInfo;
import dev.nexus.pluginmanager.integration.SupportLevel;
import dev.nexus.pluginmanager.perf.ServerMetrics;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** The dashboard: one button per area with a short summary, each shown only to players who may open the area. */
public final class MainMenu extends Menu {

    private final PmGui gui;
    private final GuiData data;
    private final MenuTemplate template;

    public MainMenu(PmGui gui, GuiData data) {
        this(gui, data, gui.template("main"));
    }

    private MainMenu(PmGui gui, GuiData data, MenuTemplate template) {
        super(gui.plugin(), template.title(null), template.rows());
        this.gui = gui;
        this.data = data;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void render() {
        var plugins = data.snapshot().plugins();
        long enabled = plugins.stream().filter(PluginInfo::enabled).count();
        long nexus = plugins.stream().filter(PluginInfo::nexus).count();
        long installed = data.integrations().stream().filter(s -> s.level() != SupportLevel.NOT_INSTALLED).count();
        long problems = data.problemCount();
        var monitor = gui.plugin().errors();
        ServerMetrics m = ServerMetrics.read(gui.plugin().getServer());
        Placeholders ph = Placeholders.create().add("total", plugins.size()).add("enabled", enabled)
                .add("disabled", plugins.size() - enabled).add("nexus", nexus).add("third", plugins.size() - nexus)
                .add("installed", installed).add("known", data.integrations().size()).add("findings", data.findings().size())
                .parsed("problems", problems == 0 ? "<#5CE1A0>none" : "<#FF5C7A>" + problems).add("notes", data.noteCount())
                .add("groups", monitor == null ? 0 : monitor.collector().groups().size())
                .parsed("monitor", gui.text(monitor != null && monitor.running() ? "monitor-on" : "monitor-off"))
                .add("tps", m.tps1m().isPresent() ? String.format(Locale.ROOT, "%.1f", m.tps1m().getAsDouble()) : "?")
                .add("mspt", m.msptAverage().isPresent() ? String.format(Locale.ROOT, "%.1f", m.msptAverage().getAsDouble()) : "?")
                .add("memory", m.usedMemoryMb() + "/" + m.maxMemoryMb() + " MB")
                .parsed("updates", gui.text(gui.plugin().updates().enabled() ? "updates-on" : "updates-off"));
        Map<String, Consumer<MenuClick>> handlers = new HashMap<>();
        for (String id : new String[]{"plugins", "integrations", "dependencies", "errors", "performance", "configs", "backups", "updates"}) {
            handlers.put(id, click -> open(click, id));
        }
        handlers.put("reload-self", this::reloadSelf);
        template.apply(this, ph, handlers);
    }

    private void open(MenuClick click, String id) {
        Player player = click.player();
        String permission = PmGui.MENU_PERMISSIONS.get(id);
        if (!gui.check(player, permission)) {
            return;
        }
        gui.open(player, id, null, this);
    }

    private void reloadSelf(MenuClick click) {
        Player player = click.player();
        if (!gui.check(player, "pluginmanager.reload")) {
            return;
        }
        gui.plugin().reload();
        gui.plugin().nexus().audit().record(player, gui.plugin(), "pluginmanager.reload", "NexusPluginManager", "from the GUI");
        gui.tell(player, "reloaded", Placeholders.create());
        player.closeInventory();
    }
}
