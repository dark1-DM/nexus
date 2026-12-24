package dev.nexus.menus.style;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.function.Function;

/**
 * A row of tabs for panels that belong together, such as the pages of the server menu. A tab opens its panel as a
 * sibling of the current one (same parent, unless the tab's menu already has one), so the back button never leads
 * back through the tabs. The tab of the open
 * panel is shown with a glint and does nothing.
 */
public final class PanelTabs {

    /** One tab: its button and the panel it opens for a player. */
    public record Tab(ItemStack button, Function<Player, Menu> target) {
    }

    private PanelTabs() {
    }

    /**
     * Puts the tabs into {@code slots}, one tab per slot in order. Extra tabs or slots are ignored.
     *
     * @param active index of the tab that is open now, or -1 when none of them is
     */
    public static void place(Menu menu, List<Integer> slots, List<Tab> tabs, int active) {
        for (int i = 0; i < Math.min(slots.size(), tabs.size()); i++) {
            Tab tab = tabs.get(i);
            if (i == active) {
                menu.set(slots.get(i), MenuItem.display(ItemBuilder.from(tab.button()).glow(true).build()));
            } else {
                menu.set(slots.get(i), MenuItem.of(tab.button(), click -> open(menu, tab, click.player())));
            }
        }
    }

    private static void open(Menu from, Tab tab, Player player) {
        Menu target = tab.target().apply(player);
        if (target != null) {
            if (!target.hasParent()) {
                target.parent(from.parent());
            }
            target.open(player);
        }
    }
}
