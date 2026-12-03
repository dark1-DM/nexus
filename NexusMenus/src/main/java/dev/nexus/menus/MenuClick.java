package dev.nexus.menus;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;

/**
 * A click on a menu item.
 *
 * @param player the clicking player
 * @param menu   the menu clicked
 * @param slot   slot index in the menu
 * @param type   click type (left, right, shift-left, ...)
 * @param event  the underlying (already cancelled) event; null when the click came from a Bedrock form
 */
public record MenuClick(Player player, Menu menu, int slot, ClickType type, InventoryClickEvent event) {

    public boolean isLeft() {
        return type.isLeftClick();
    }

    public boolean isRight() {
        return type.isRightClick();
    }

    public boolean isShift() {
        return type.isShiftClick();
    }
}
