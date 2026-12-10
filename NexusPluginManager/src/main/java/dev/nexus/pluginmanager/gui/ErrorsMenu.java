package dev.nexus.pluginmanager.gui;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.pluginmanager.errors.ErrorGroup;
import dev.nexus.pluginmanager.errors.ErrorMonitor;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Recorded warnings and errors, grouped; newest first. Clearing asks for confirmation. */
public final class ErrorsMenu extends ListMenu {

    private final String pluginFilter;

    public ErrorsMenu(PmGui gui, String pluginFilter) {
        super(gui, "errors", Placeholders.create().add("scope", pluginFilter == null || pluginFilter.isBlank() ? "All plugins" : pluginFilter), true);
        this.pluginFilter = pluginFilter == null || pluginFilter.isBlank() ? null : pluginFilter;
    }

    private List<ErrorGroup> scoped() {
        ErrorMonitor monitor = gui.plugin().errors();
        if (monitor == null) {
            return List.of();
        }
        return monitor.collector().groups().stream()
                .filter(g -> pluginFilter == null || g.plugin().equalsIgnoreCase(pluginFilter))
                .sorted(Comparator.comparingLong(ErrorGroup::lastSeen).reversed()).toList();
    }

    /** The groups listed with the current search. */
    public List<ErrorGroup> visible() {
        return scoped().stream().filter(g -> matches(g.plugin(), g.id(), g.level(), g.exception(), g.message())).toList();
    }

    @Override
    protected List<MenuItem> entries() {
        long now = System.currentTimeMillis();
        List<MenuItem> out = new ArrayList<>();
        for (ErrorGroup g : visible()) {
            Placeholders ph = Placeholders.create().add("plugin", g.plugin().isEmpty() ? "?" : g.plugin()).add("level", g.level())
                    .add("id", g.id()).add("count", g.count()).add("last", gui.ago(now - g.lastSeen()))
                    .add("text", shorten(g.exception().isEmpty() ? g.message() : g.exception() + ": " + g.message()));
            var stack = PmGui.retype(template.item("error-item", ph), g.level().equalsIgnoreCase("ERROR")
                    ? Material.RED_CONCRETE : Material.ORANGE_CONCRETE);
            out.add(MenuItem.of(stack, click -> {
                if (allowed(click, "pluginmanager.errors")) {
                    child(click, detail(g, now));
                }
            }));
        }
        return out;
    }

    private static String shorten(String text) {
        String one = text.replace('\n', ' ');
        return one.length() > 70 ? one.substring(0, 70) + "..." : one;
    }

    private LinesMenu detail(ErrorGroup g, long now) {
        List<LinesMenu.Line> lines = new ArrayList<>();
        lines.add(new LinesMenu.Line(Material.PAPER, "<white><bold><plugin> <dark_gray>[<level>]",
                List.of("<gray>Id: <white><id> <gray>Seen: <white>x<count>",
                        "<gray>First: <white><first> ago <gray>Last: <white><last> ago",
                        "<gray>Attributed by: <white><method>"),
                Placeholders.create().add("plugin", g.plugin().isEmpty() ? "?" : g.plugin()).add("level", g.level())
                        .add("id", g.id()).add("count", g.count()).add("first", gui.ago(now - g.firstSeen()))
                        .add("last", gui.ago(now - g.lastSeen()))
                        .add("method", g.method().name().toLowerCase(Locale.ROOT).replace('_', ' '))));
        lines.add(new LinesMenu.Line(Material.WRITABLE_BOOK, "<gray><message>", List.of(),
                Placeholders.create().add("message", g.message())));
        for (String line : g.stack().isEmpty() ? new String[0] : g.stack().split("\n")) {
            lines.add(new LinesMenu.Line(Material.GRAY_STAINED_GLASS_PANE, "<dark_gray><line>", List.of(),
                    Placeholders.create().add("line", line.strip())));
        }
        lines.add(new LinesMenu.Line(Material.BARRIER, "<#FFB454>" + gui.text("sensitive-note"), List.of(), Placeholders.create()));
        return new LinesMenu(gui, gui.text("heading-error") + " " + g.id(), lines);
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item(gui.plugin().errors() == null ? "disabled-item" : "empty-item", frame()));
    }

    @Override
    protected Placeholders frame() {
        return Placeholders.create().add("count", scoped().size())
                .add("scope-text", pluginFilter == null ? "of every plugin" : "of " + pluginFilter);
    }

    @Override
    protected Map<String, Consumer<MenuClick>> actions() {
        return Map.of("clear-errors", this::clear);
    }

    private void clear(MenuClick click) {
        if (!allowed(click, "pluginmanager.errors.clear")) {
            return;
        }
        ErrorMonitor monitor = gui.plugin().errors();
        if (monitor == null || scoped().isEmpty()) {
            gui.tell(click.player(), "nothing-to-clear", Placeholders.create());
            return;
        }
        ConfirmMenu.builder(gui.plugin())
                .question(gui.text("confirm-clear"))
                .placeholders(Placeholders.create().add("count", scoped().size()).add("scope", pluginFilter == null ? "every plugin" : pluginFilter))
                .parent(this)
                .onConfirm(p -> {
                    if (!gui.check(p, "pluginmanager.errors.clear")) {
                        return;
                    }
                    int removed = monitor.clear(pluginFilter);
                    gui.plugin().nexus().audit().record(p, gui.plugin(), "pluginmanager.errors.clear",
                            pluginFilter == null ? "all" : pluginFilter, removed + " removed (GUI)");
                    gui.tell(p, "errors-cleared", Placeholders.create().add("count", removed));
                    refresh();
                    open(p);
                })
                .open(click.player());
    }
}
