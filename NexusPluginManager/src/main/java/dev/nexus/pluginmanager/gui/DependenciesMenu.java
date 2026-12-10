package dev.nexus.pluginmanager.gui;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.pluginmanager.DependencyIssue;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Dependency problems (red) and notes (yellow), for the whole server or one plugin. */
public final class DependenciesMenu extends ListMenu {

    private final GuiData data;
    private final String plugin;
    private boolean notes;

    public DependenciesMenu(PmGui gui, GuiData data, String plugin) {
        super(gui, "dependencies", Placeholders.create().add("scope", plugin == null || plugin.isBlank() ? "Server" : plugin), true);
        this.data = data;
        this.plugin = plugin == null || plugin.isBlank() ? null : plugin;
        this.notes = this.plugin != null;
    }

    /** The issues listed with the current switch. */
    public List<DependencyIssue> visible() {
        return (plugin == null ? data.issues() : data.issuesOf(plugin)).stream()
                .filter(i -> notes || i.type().problem())
                .filter(i -> matches(i.plugin(), i.other(), i.detail())).toList();
    }

    @Override
    protected List<MenuItem> entries() {
        return visible().stream().map(i -> {
            Placeholders ph = Placeholders.create().add("plugin", i.plugin()).add("detail", i.detail());
            return MenuItem.display(template.item(i.type().problem() ? "problem-item" : "note-item", ph));
        }).toList();
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", frame()));
    }

    @Override
    protected Placeholders frame() {
        return Placeholders.create().add("shown", gui.text(notes ? "shown-all" : "shown-problems"));
    }

    @Override
    protected Map<String, Consumer<MenuClick>> actions() {
        return Map.of("toggle-notes", click -> {
            notes = !notes;
            setPage(0);
            refresh();
        });
    }
}
