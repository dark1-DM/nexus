package dev.nexus.essentials;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** The /trash bin: an inventory whose contents are thrown away when it is closed. */
public final class TrashListener implements Listener {

    private static final class Bin implements InventoryHolder {
        private Inventory inventory;

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    public static void open(Player player, Component title) {
        Bin bin = new Bin();
        bin.inventory = Bukkit.createInventory(bin, 36, title);
        player.openInventory(bin.inventory);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder(false) instanceof Bin) {
            event.getInventory().clear();
        }
    }
}
