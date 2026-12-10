package dev.nexus.pluginmanager.gui;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.pluginmanager.PluginInfo;
import dev.nexus.pluginmanager.integration.SupportLevel;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/** Every loaded plugin, with search and a filter; a click opens the plugin's page. */
public final class PluginsMenu extends ListMenu {

    /** What the filter button cycles through. */
    public enum Filter { ALL, NEXUS, THIRD_PARTY, DISABLED, PROBLEMS }

    private final GuiData data;
    private Filter filter = Filter.ALL;

    public PluginsMenu(PmGui gui, GuiData data) {
        super(gui, "plugins", Placeholders.create().add("count", data.snapshot().plugins().size()), true);
        this.data = data;
    }

    public Filter filter() {
        return filter;
    }

    public void filter(Filter filter) {
        this.filter = filter;
        setPage(0);
    }

    private boolean passes(PluginInfo p) {
        return switch (filter) {
            case ALL -> true;
            case NEXUS -> p.nexus();
            case THIRD_PARTY -> !p.nexus();
            case DISABLED -> !p.enabled();
            case PROBLEMS -> !data.problemsOf(p.name()).isEmpty() || !p.enabled();
        };
    }

    /** The plugins this menu lists with the current filter and search. */
    public List<PluginInfo> visible() {
        return data.snapshot().plugins().stream().filter(this::passes)
                .filter(p -> matches(p.name(), p.version(), String.join(" ", p.authors()), p.description()))
                .sorted(java.util.Comparator.comparing(PluginInfo::name, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (PluginInfo p : visible()) {
            var problems = data.problemsOf(p.name());
            var level = data.integrationOf(p.name()).map(s -> s.level()).orElse(null);
            String status = !p.enabled() ? "<#FF5C7A>● " + gui.text("state-disabled")
                    : problems.isEmpty() ? "<#5CE1A0>● " + gui.text("state-enabled")
                    : "<#FFB454>● " + gui.text("state-problems");
            Placeholders ph = Placeholders.create().add("name", p.name()).add("version", p.version())
                    .parsed("status", status).add("kind", gui.text(p.nexus() ? "kind-nexus" : "kind-third"))
                    .parsed("level", level == null ? "<dark_gray>-" : gui.level(level)).add("order", p.loadIndex() + 1);
            ItemBuilder b = template.itemBuilder("plugin-item", ph);
            int shown = 0;
            for (var issue : problems) {
                if (shown++ == 3) {
                    break;
                }
                b.addLore(List.of("<#FF5C7A>! <issue>"), Placeholders.create().add("issue", issue.detail()));
            }
            Material m = !p.enabled() ? Material.GRAY_CONCRETE : !problems.isEmpty() ? Material.RED_CONCRETE
                    : p.nexus() ? Material.PURPLE_CONCRETE : Material.LIME_CONCRETE;
            out.add(MenuItem.of(PmGui.retype(b.build(), m), click -> {
                if (allowed(click, "pluginmanager.info")) {
                    gui.open(click.player(), "plugin", p.name(), this);
                }
            }));
        }
        return out;
    }

    @Override
    protected Placeholders frame() {
        return Placeholders.create().add("filter", gui.text("filter-" + filter.name().toLowerCase(Locale.ROOT)))
                .add("count", visible().size());
    }

    @Override
    protected Map<String, Consumer<MenuClick>> actions() {
        return Map.of("cycle-filter", click -> {
            Filter[] all = Filter.values();
            filter(all[(filter.ordinal() + 1) % all.length]);
            refresh();
        });
    }

    /** Levels shown for plugins without an adapter are read from the evaluation, never assumed. */
    static boolean isTested(SupportLevel level) {
        return level == SupportLevel.FULLY_TESTED;
    }
}
