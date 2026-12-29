package dev.nexus.menus;

import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * The single listener behind every Nexus {@link Menu}. It cancels all item movement involving a menu
 * (clicks in either inventory, shift-clicks, number keys, double-click collecting, drags) and dispatches
 * clicks on menu slots to their actions, with a short per-player click cooldown to stop spam.
 */
public final class MenuListener implements Listener {

    private final Plugin plugin;
    private final Map<UUID, Long> lastClick = new ConcurrentHashMap<>();
    private volatile long clickCooldownMs = 150;
    private volatile String clickSound = null;

    public MenuListener(Plugin plugin) {
        this.plugin = plugin;
    }

    public void configure(long clickCooldownMs, String clickSound) {
        this.clickCooldownMs = Math.max(0, clickCooldownMs);
        this.clickSound = clickSound;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder(false) instanceof Menu menu)) {
            return;
        }
        // Never let anything move while a menu is open.
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() == null) {
            return;
        }
        if (!menu.canOpen(player)) {
            // The permission was taken away while the menu was open. Closing from inside a click is not safe.
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.getOpenInventory().getTopInventory().getHolder(false) == menu) {
                    player.closeInventory();
                    if (GuiContext.messages() != null) {
                        GuiContext.messages().send(player, "gui.no-access");
                    }
                }
            });
            return;
        }
        long now = System.currentTimeMillis();
        if (event.getClickedInventory() != top) {
            if (LockedItem.is(event.getCurrentItem())) {
                return; // never offered, attached or listed by a menu
            }
            Long lastBottom = lastClick.put(player.getUniqueId(), now);
            if (lastBottom == null || now - lastBottom >= clickCooldownMs) {
                try {
                    menu.handleBottomClick(new MenuClick(player, menu, event.getSlot(), event.getClick(), event));
                } catch (RuntimeException e) {
                    menu.owner().getLogger().log(Level.SEVERE, "Error handling inventory click in " + menu.getClass().getSimpleName(), e);
                }
            }
            return;
        }
        Long last = lastClick.put(player.getUniqueId(), now);
        if (last != null && now - last < clickCooldownMs) {
            return;
        }
        int slot = event.getSlot();
        MenuItem item = menu.itemAt(slot);
        if (item == null || item.action() == null) {
            return;
        }
        GuiContext.sounds().play(player, clickSound != null ? clickSound : GuiContext.clickSound());
        try {
            menu.handleClick(new MenuClick(player, menu, slot, event.getClick(), event));
        } catch (RuntimeException e) {
            menu.owner().getLogger().log(Level.SEVERE, "Error handling click in " + menu.getClass().getSimpleName(), e);
        }
    }

    /**
     * Cancels again after every other plugin has run: a plugin listening at a later priority that un-cancels clicks
     * (some inventory and chest-sort plugins do) must never let items move in or out of a Nexus menu.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void enforceClick(InventoryClickEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof Menu && !event.isCancelled()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void enforceDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof Menu && !event.isCancelled()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof Menu) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        if (event.getInventory().getHolder(false) instanceof Menu menu && event.getPlayer() instanceof Player player) {
            try {
                menu.handleClose(player);
            } catch (RuntimeException e) {
                menu.owner().getLogger().log(Level.SEVERE, "Error closing " + menu.getClass().getSimpleName(), e);
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        lastClick.remove(event.getPlayer().getUniqueId());
        PanelTrail.clear(event.getPlayer());
    }

    /** Closes menus belonging to a plugin that is being disabled so no stale GUI stays open. */
    @EventHandler
    public void onPluginDisable(PluginDisableEvent event) {
        closeMenus(event.getPlugin());
    }

    /**
     * Re-renders every open menu matching {@code filter} for every viewer, e.g. after data changed.
     * Call from the main thread.
     */
    public void refreshMenus(java.util.function.Predicate<Menu> filter) {
        java.util.Set<Menu> done = new java.util.HashSet<>();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            Inventory top = player.getOpenInventory().getTopInventory();
            if (top != null && top.getHolder(false) instanceof Menu menu && filter.test(menu) && done.add(menu)) {
                menu.refresh();
            }
        }
    }

    public void closeMenus(Plugin owner) {
        List<HumanEntity> toClose = new ArrayList<>();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            Inventory top = player.getOpenInventory().getTopInventory();
            if (top != null && top.getHolder(false) instanceof Menu menu
                    && (owner == null || menu.owner() == owner)) {
                toClose.add(player);
            }
        }
        toClose.forEach(HumanEntity::closeInventory);
    }
}
