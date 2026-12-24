package dev.nexus.menus.style;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/**
 * The header tile shared by the main panels: the viewer's head, their name and balance. The look comes from an item
 * in the menu's own yml (a {@code PLAYER_HEAD}); this fills in {@code <player>} and {@code <balance>} and sets the owner.
 */
public final class PanelHeader {

    private PanelHeader() {
    }

    /**
     * @param path  item path in the template, e.g. {@code header-item}
     * @param extra more placeholders for the same item, may be null
     */
    public static ItemStack item(MenuTemplate template, String path, Player viewer, NexusAPI core, Placeholders extra) {
        Placeholders ph = extra == null ? Placeholders.create() : extra;
        ph.add("player", viewer.getName()).add("balance", core.economy().format(core.economy().getBalance(viewer)));
        return template.itemBuilder(path, ph).skullOwner(viewer).build();
    }
}
