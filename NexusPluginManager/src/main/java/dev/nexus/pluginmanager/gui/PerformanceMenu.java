package dev.nexus.pluginmanager.gui;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.pluginmanager.perf.ServerMetrics;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalDouble;
import java.util.function.Consumer;

/** TPS, tick time, memory, uptime and per-world counts. Values the server cannot give are shown as "n/a", never guessed. */
public final class PerformanceMenu extends Menu {

    private final PmGui gui;
    private final MenuTemplate template;

    public PerformanceMenu(PmGui gui) {
        this(gui, gui.template("performance"));
    }

    private PerformanceMenu(PmGui gui, MenuTemplate template) {
        super(gui.plugin(), template.title(null), template.rows());
        this.gui = gui;
        this.template = template;
        template.configure(this);
    }

    private static String num(OptionalDouble value) {
        return value.isPresent() ? String.format(Locale.ROOT, "%.2f", value.getAsDouble()) : "n/a";
    }

    @Override
    protected void render() {
        ServerMetrics m = ServerMetrics.read(gui.plugin().getServer());
        StringBuilder worlds = new StringBuilder();
        List<ServerMetrics.WorldMetrics> list = m.worlds();
        int max = Math.max(1, gui.plugin().settings().getInt("display.max-listed", 15));
        for (int i = 0; i < Math.min(max, list.size()); i++) {
            var w = list.get(i);
            worlds.append(i == 0 ? "" : "\n").append("<white>").append(w.name()).append(" <gray>").append(w.chunks()).append("/")
                    .append(w.entities()).append("/").append(w.tileEntities()).append("/").append(w.players());
        }
        if (list.size() > max) {
            worlds.append("\n<gray>... and ").append(list.size() - max).append(" more");
        }
        String spark = gui.plugin().getServer().getPluginManager().getPlugin("spark") != null
                ? "spark is installed: use /spark for a per-plugin profile." : "Install spark for a per-plugin profile.";
        long percent = m.maxMemoryMb() <= 0 ? 0 : Math.round(100.0 * m.usedMemoryMb() / m.maxMemoryMb());
        Placeholders ph = Placeholders.create().add("tps1", num(m.tps1m())).add("tps5", num(m.tps5m())).add("tps15", num(m.tps15m()))
                .add("mspt", num(m.msptAverage())).add("used", m.usedMemoryMb()).add("max", m.maxMemoryMb())
                .add("percent", percent + "%").add("players", m.onlinePlayers())
                .add("uptime", gui.plugin().nexus().time().formatSeconds(m.uptimeSeconds()))
                .parsed("worlds", worlds.length() == 0 ? "<gray>n/a" : worlds.toString()).add("spark", spark);
        Map<String, Consumer<MenuClick>> handlers = Map.of("refresh", click -> {
            if (gui.check(click.player(), "pluginmanager.performance")) {
                refresh();
            }
        });
        template.apply(this, ph, handlers);
    }
}
