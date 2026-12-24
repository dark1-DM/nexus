package dev.nexus.hub.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.hub.NexusHub;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.style.PanelHeader;
import dev.nexus.menus.style.PanelTabs;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** The header tile and the three tabs (home, all plugins, getting started) shared by the server menu and its lists. */
final class HubTabs {

    /** Which tab the menu is. */
    static final int HOME = 0;
    static final int ALL = 1;
    static final int NONE = -1;

    private HubTabs() {
    }

    static void place(NexusHub plugin, Menu menu, MenuTemplate template, int active, boolean header) {
        Player viewer = menu.viewer();
        if (viewer == null) {
            return;
        }
        Placeholders none = Placeholders.create();
        MenuTemplate home = MenuTemplate.from(plugin.menus().getSection("hub"));
        List<PanelTabs.Tab> tabs = List.of(
                new PanelTabs.Tab(home.item("tab-home", none), p -> new HubMenu(plugin)),
                new PanelTabs.Tab(home.item("tab-all", none), p -> new ListMenu(plugin, null)),
                new PanelTabs.Tab(home.item("tab-start", none),
                        p -> new EntryMenu(plugin, plugin.catalog().gettingStarted()).parent(menu)));
        List<Integer> slots = new ArrayList<>(template.slots('1'));
        slots.addAll(template.slots('2'));
        slots.addAll(template.slots('3'));
        PanelTabs.place(menu, slots, tabs, active);
        for (int slot : header ? template.slots('I') : List.<Integer>of()) {
            menu.set(slot, dev.nexus.menus.MenuItem.display(PanelHeader.item(template, "header-item", viewer, plugin.nexus(),
                    Placeholders.of("available", plugin.visible(viewer, null).size()))));
        }
    }
}
