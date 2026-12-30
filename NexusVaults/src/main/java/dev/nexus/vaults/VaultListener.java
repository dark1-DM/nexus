package dev.nexus.vaults;

import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.ItemStack;

/** The rules of a vault: who may move items in which direction, and which items may not go in at all. */
final class VaultListener implements Listener {

    private final NexusVaults plugin;

    VaultListener(NexusVaults plugin) {
        this.plugin = plugin;
    }

    private static boolean empty(ItemStack item) {
        return item == null || item.getType() == Material.AIR;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof Vault vault) || !(e.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (!player.getUniqueId().equals(vault.viewer)) {
            e.setCancelled(true);
            return;
        }
        boolean put = false;
        boolean take = false;
        ItemStack entering = null;
        InventoryAction action = e.getAction();
        boolean top = e.getRawSlot() >= 0 && e.getRawSlot() < e.getView().getTopInventory().getSize();
        if (action == InventoryAction.COLLECT_TO_CURSOR) {
            take = true; // a double click can pull from the vault wherever it is made
        } else if (!top) {
            if (action == InventoryAction.MOVE_TO_OTHER_INVENTORY) {
                put = !empty(e.getCurrentItem());
                entering = e.getCurrentItem();
            }
        } else {
            switch (action) {
                case NOTHING -> {
                }
                case PLACE_ALL, PLACE_ONE, PLACE_SOME -> {
                    put = true;
                    entering = e.getCursor();
                }
                case PICKUP_ALL, PICKUP_HALF, PICKUP_ONE, PICKUP_SOME, MOVE_TO_OTHER_INVENTORY, DROP_ALL_SLOT, DROP_ONE_SLOT, CLONE_STACK -> take = true;
                case DROP_ALL_CURSOR, DROP_ONE_CURSOR -> {
                }
                case HOTBAR_SWAP, HOTBAR_MOVE_AND_READD -> {
                    ItemStack other = e.getHotbarButton() >= 0 ? player.getInventory().getItem(e.getHotbarButton())
                            : player.getInventory().getItemInOffHand();
                    put = !empty(other);
                    take = !empty(e.getCurrentItem());
                    entering = other;
                }
                default -> { // swaps and anything newer (bundles): needs both
                    put = true;
                    take = true;
                    entering = e.getCursor();
                }
            }
        }
        if (put && !vault.canPut.getAsBoolean()) {
            refuse(e, player, "error.no-put");
        } else if (take && !vault.canTake.getAsBoolean()) {
            refuse(e, player, "error.no-take");
        } else if (put && !empty(entering) && plugin.blocked(entering.getType())) {
            refuse(e, player, "error.blocked");
        }
    }

    private void refuse(InventoryClickEvent e, Player player, String message) {
        e.setCancelled(true);
        plugin.messages().send(player, message);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent e) {
        if (!(e.getView().getTopInventory().getHolder(false) instanceof Vault vault) || !(e.getWhoClicked() instanceof Player player)) {
            return;
        }
        int size = e.getView().getTopInventory().getSize();
        if (e.getRawSlots().stream().noneMatch(slot -> slot < size)) {
            return;
        }
        String refused = !player.getUniqueId().equals(vault.viewer) || !vault.canPut.getAsBoolean() ? "error.no-put"
                : !empty(e.getOldCursor()) && plugin.blocked(e.getOldCursor().getType()) ? "error.blocked" : null;
        if (refused != null) {
            e.setCancelled(true);
            plugin.messages().send(player, refused);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void afterClick(InventoryClickEvent e) {
        if (!e.isCancelled() && e.getView().getTopInventory().getHolder(false) instanceof Vault vault) {
            plugin.service().changed(vault);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void afterDrag(InventoryDragEvent e) {
        if (!e.isCancelled() && e.getView().getTopInventory().getHolder(false) instanceof Vault vault) {
            plugin.service().changed(vault);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent e) {
        if (e.getInventory().getHolder(false) instanceof Vault vault && e.getPlayer() instanceof Player player) {
            plugin.service().closed(vault, player);
        }
    }
}
