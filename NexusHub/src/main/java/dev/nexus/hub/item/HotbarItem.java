package dev.nexus.hub.item;

import dev.nexus.core.event.NexusPlayerLoadedEvent;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.hub.NexusHub;
import dev.nexus.hub.menu.HubMenu;
import dev.nexus.menus.LockedItem;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.data.Openable;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/**
 * The server menu item in the hotbar: a right click (or tap) opens /menu. It only goes into an empty slot and cannot be
 * dropped, moved or lost on death. Players hide it with /menu item; the choice is stored on the player.
 */
public final class HotbarItem implements Listener {

    private final NexusHub plugin;
    private final NamespacedKey hidden;

    public HotbarItem(NexusHub plugin) {
        this.plugin = plugin;
        this.hidden = new NamespacedKey(plugin, "menu-item-hidden");
    }

    public boolean enabled() {
        return plugin.settingsFile().getBoolean("menu-item.enabled", true);
    }

    private int slot() {
        return Math.max(0, Math.min(8, plugin.settingsFile().getInt("menu-item.slot", 9) - 1));
    }

    public boolean hidden(Player player) {
        return player.getPersistentDataContainer().has(hidden, PersistentDataType.BYTE);
    }

    public ItemStack create(Player player) {
        Material material = Material.matchMaterial(plugin.settingsFile().getString("menu-item.material", "CLOCK"));
        ItemStack item = new ItemStack(material == null || !material.isItem() || material.isAir() ? Material.CLOCK : material);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(TextFormatter.parseItem(plugin.messages().text("menu-item.name", "Server menu", player)));
        meta.lore(java.util.List.of(TextFormatter.parseItem(plugin.messages().text("menu-item.lore", "Click to open", player))));
        LockedItem.mark(meta);
        item.setItemMeta(meta);
        return item;
    }

    /** Gives, keeps or takes away the item according to the config and the player's choice. False when there is no room. */
    public boolean update(Player player) {
        PlayerInventory inventory = player.getInventory();
        boolean wanted = enabled() && !hidden(player) && player.hasPermission("nexushub.use");
        boolean has = false;
        for (int i = 0; i < inventory.getSize(); i++) {
            if (LockedItem.is(inventory.getItem(i))) {
                if (!wanted || has) {
                    inventory.setItem(i, null);
                }
                has = true;
            }
        }
        if (!wanted || has) {
            return true;
        }
        ItemStack current = inventory.getItem(slot());
        if (current != null && !current.getType().isAir()) {
            return false;
        }
        inventory.setItem(slot(), create(player));
        return true;
    }

    /** /menu item: hides or shows it for this player and returns true when it is now hidden. */
    public boolean toggle(Player player) {
        boolean hide = !hidden(player);
        if (hide) {
            player.getPersistentDataContainer().set(hidden, PersistentDataType.BYTE, (byte) 1);
        } else {
            player.getPersistentDataContainer().remove(hidden);
        }
        return hide;
    }

    @EventHandler
    public void onLoaded(NexusPlayerLoadedEvent event) {
        update(event.getPlayer());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (player.isOnline()) {
                update(player);
            }
        });
    }

    /** Before anything that collects drops (graves, loot), so the item never ends up on the ground. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(PlayerDeathEvent event) {
        event.getDrops().removeIf(LockedItem::is);
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent event) {
        if (!LockedItem.is(event.getItem())) {
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        var block = event.getClickedBlock();
        if (block != null && (block.getBlockData() instanceof Openable || block.getState() instanceof InventoryHolder)) {
            return; // doors and chests still open while the item is in hand
        }
        event.setCancelled(true);
        if (event.getHand() == EquipmentSlot.HAND && event.getPlayer().hasPermission("nexushub.use")) {
            new HubMenu(plugin).open(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onDrop(PlayerDropItemEvent event) {
        if (LockedItem.is(event.getItemDrop().getItemStack())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onSwap(PlayerSwapHandItemsEvent event) {
        if (LockedItem.is(event.getMainHandItem()) || LockedItem.is(event.getOffHandItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        ItemStack swapped = null;
        if (event.getClick() == ClickType.NUMBER_KEY && event.getHotbarButton() >= 0) {
            swapped = player.getInventory().getItem(event.getHotbarButton());
        } else if (event.getClick() == ClickType.SWAP_OFFHAND) {
            swapped = player.getInventory().getItemInOffHand();
        }
        if (LockedItem.is(event.getCurrentItem()) || LockedItem.is(swapped)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onEntity(PlayerInteractEntityEvent event) {
        // item frames and the like would take the item out of the inventory
        if (LockedItem.is(event.getPlayer().getInventory().getItem(event.getHand()))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onArmorStand(PlayerArmorStandManipulateEvent event) {
        if (LockedItem.is(event.getPlayerItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onPlace(BlockPlaceEvent event) {
        if (LockedItem.is(event.getItemInHand())) {
            event.setCancelled(true); // the configured material may be a block
        }
    }
}
