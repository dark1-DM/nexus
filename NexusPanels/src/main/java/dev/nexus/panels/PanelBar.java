package dev.nexus.panels;

import dev.nexus.core.item.ItemParser;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.style.PanelHeader;
import dev.nexus.menus.style.PanelTabs;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** The header tile and the tab row the panels share, built on NexusMenus' {@link PanelHeader} and {@link PanelTabs}. */
final class PanelBar {

    private static final List<NexusPanels.Kind> PLAYER = List.of(NexusPanels.Kind.PROFILE, NexusPanels.Kind.MYDAY);
    private static final List<NexusPanels.Kind> STAFF = List.of(NexusPanels.Kind.MODERATION, NexusPanels.Kind.ECONOMY, NexusPanels.Kind.HEALTH);

    private PanelBar() {
    }

    /** The tabs a panel belongs to, or an empty list. */
    static List<NexusPanels.Kind> group(NexusPanels.Kind kind) {
        if (PLAYER.contains(kind)) {
            return PLAYER;
        }
        return STAFF.contains(kind) ? STAFF : List.of();
    }

    /** Places the viewer's header tile where the template has {@code header-item} (layout character 'I'). */
    static void header(NexusPanels plugin, PanelMenu menu, MenuTemplate template, Player viewer) {
        if (template.section().isConfigurationSection("header-item")) {
            for (int slot : template.slots('I')) {
                menu.set(slot, MenuItem.display(PanelHeader.item(template, "header-item", viewer, plugin.nexus(), null)));
            }
        }
    }

    /** Places the tabs of the panel's group in the layout slots '1', '2' and '3'; only panels the viewer may open get one. */
    static void tabs(NexusPanels plugin, PanelMenu menu, MenuTemplate template, NexusPanels.Kind active, Player viewer) {
        List<Integer> slots = new ArrayList<>(template.slots('1'));
        slots.addAll(template.slots('2'));
        slots.addAll(template.slots('3'));
        if (slots.isEmpty()) {
            return;
        }
        List<PanelTabs.Tab> tabs = new ArrayList<>();
        int current = -1;
        for (NexusPanels.Kind kind : group(active)) {
            if (!viewer.hasPermission(kind.permission) || !plugin.available(kind)) {
                continue;
            }
            if (kind == active) {
                current = tabs.size();
            }
            var look = plugin.menus().getSection("tabs." + kind.id);
            if (look != null) {
                tabs.add(new PanelTabs.Tab(ItemParser.parse(look, null), p -> plugin.create(kind, p, p)));
            }
        }
        PanelTabs.place(menu, slots, tabs, current);
    }
}
