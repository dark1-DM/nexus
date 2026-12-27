package dev.nexus.menus;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/**
 * Marks an item a plugin keeps in a player's inventory (such as the server menu item). Menus that take items from the
 * inventory ignore it, and commands that sell or give away the held item refuse it.
 */
public final class LockedItem {

    private static final NamespacedKey KEY = new NamespacedKey("nexus", "locked-item");

    private LockedItem() {
    }

    public static void mark(ItemMeta meta) {
        meta.getPersistentDataContainer().set(KEY, PersistentDataType.BYTE, (byte) 1);
    }

    public static boolean is(ItemStack item) {
        return item != null && item.hasItemMeta() && item.getItemMeta().getPersistentDataContainer().has(KEY, PersistentDataType.BYTE);
    }
}
