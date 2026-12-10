package dev.nexus.loot.menu;

import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** Null-safe access to the menu a player has open. */
final class Holders {

    private Holders() {
    }

    static InventoryHolder of(Player player) {
        Inventory top = player.getOpenInventory().getTopInventory();
        return top == null ? null : top.getHolder(false);
    }
}
