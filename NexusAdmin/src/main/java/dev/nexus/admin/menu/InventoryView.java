package dev.nexus.admin.menu;

import dev.nexus.admin.NexusAdmin;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/**
 * A player's inventory or ender chest. With the edit permission the live inventory opens (logged); without it a
 * read-only copy that can't be taken from.
 */
public final class InventoryView extends Menu {

    private final ItemStack[] contents;

    private InventoryView(NexusAdmin plugin, String title, int rows, ItemStack[] contents) {
        super(plugin, MiniMessage.miniMessage().deserialize(title), rows);
        this.contents = contents;
    }

    @Override
    protected void render() {
        for (int i = 0; i < contents.length && i < size(); i++) {
            ItemStack item = contents[i];
            set(i, item == null || item.getType().isAir() ? null : MenuItem.display(item.clone()));
        }
    }

    public static void inventory(NexusAdmin plugin, Player viewer, Player target, Menu back) {
        if (plugin.nexus().permissions().has(viewer, "nexusadmin.player.inventory.edit")) {
            plugin.nexus().audit().record(viewer, plugin, "admin.inventory.edit", target.getName(), "");
            viewer.openInventory(target.getInventory());
            return;
        }
        PlayerInventory inv = target.getInventory();
        // Rows 1-4: main inventory (hotbar last, like the player sees it); row 5: armour and off-hand.
        ItemStack[] shown = new ItemStack[45];
        ItemStack[] storage = inv.getStorageContents();
        for (int i = 9; i < 36 && i < storage.length; i++) {
            shown[i - 9] = storage[i];
        }
        for (int i = 0; i < 9 && i < storage.length; i++) {
            shown[27 + i] = storage[i];
        }
        ItemStack[] armor = inv.getArmorContents();
        for (int i = 0; i < armor.length; i++) {
            shown[36 + i] = armor[armor.length - 1 - i];
        }
        shown[40] = inv.getItemInOffHand();
        plugin.nexus().audit().record(viewer, plugin, "admin.inventory.view", target.getName(), "");
        new InventoryView(plugin, plugin.menus().getString("inventory-title", "<gray>Inventory of <white>{player}")
                .replace("{player}", target.getName()), 5, shown).parent(back).open(viewer);
    }

    public static void enderChest(NexusAdmin plugin, Player viewer, Player target, Menu back) {
        if (plugin.nexus().permissions().has(viewer, "nexusadmin.player.enderchest.edit")) {
            plugin.nexus().audit().record(viewer, plugin, "admin.enderchest.edit", target.getName(), "");
            viewer.openInventory(target.getEnderChest());
            return;
        }
        plugin.nexus().audit().record(viewer, plugin, "admin.enderchest.view", target.getName(), "");
        new InventoryView(plugin, plugin.menus().getString("enderchest-title", "<gray>Ender chest of <white>{player}")
                .replace("{player}", target.getName()), 3, target.getEnderChest().getContents()).parent(back).open(viewer);
    }
}
