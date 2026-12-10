package dev.nexus.pluginmanager.gui;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Base of the paginated menus: slots, frame buttons and empty item come from the menu's section in menus.yml. */
abstract class ListMenu extends PaginatedMenu {

    protected final PmGui gui;
    protected final MenuTemplate template;
    private final boolean searchable;

    protected ListMenu(PmGui gui, String id, Placeholders title, boolean searchable) {
        this(gui, gui.template(id), title, searchable);
    }

    private ListMenu(PmGui gui, MenuTemplate template, Placeholders title, boolean searchable) {
        super(gui.plugin(), template.title(title), template.rows());
        this.gui = gui;
        this.template = template;
        this.searchable = searchable;
        template.configure(this);
    }

    @Override
    public boolean searchable() {
        return searchable;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    /** Placeholders for the frame buttons (counts, filter name...). */
    protected Placeholders frame() {
        return Placeholders.create();
    }

    /** Handlers for the plugin's own actions named in menus.yml. */
    protected Map<String, Consumer<MenuClick>> actions() {
        return Map.of();
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", frame()));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, frame(), actions());
    }

    /** True when the viewer still holds the permission; otherwise tells them. Every action calls this first. */
    protected boolean allowed(MenuClick click, String permission) {
        return gui.check(click.player(), permission);
    }

    /** Opens a child menu with this menu as its parent. */
    protected void child(MenuClick click, dev.nexus.menus.Menu menu) {
        menu.parent(this);
        menu.open(click.player());
    }
}
