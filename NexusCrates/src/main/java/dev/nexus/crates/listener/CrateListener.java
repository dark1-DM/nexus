package dev.nexus.crates.listener;

import dev.nexus.crates.Crate;
import dev.nexus.crates.NexusCrates;
import dev.nexus.crates.menu.PreviewMenu;
import org.bukkit.block.Block;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/** Crate blocks (open, preview, protection) and key items (can't be placed or crafted with). */
public final class CrateListener implements Listener {

    private final NexusCrates plugin;

    public CrateListener(NexusCrates plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (block == null || (event.getAction() != Action.RIGHT_CLICK_BLOCK && event.getAction() != Action.LEFT_CLICK_BLOCK)) {
            return;
        }
        Crate crate = plugin.catalog().at(block.getLocation());
        if (crate == null) {
            return;
        }
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (event.getAction() == Action.LEFT_CLICK_BLOCK) {
            if (event.getPlayer().isSneaking() && plugin.nexus().permissions().has(event.getPlayer(), "nexuscrates.admin.edit")) {
                plugin.messages().send(event.getPlayer(), "admin.break-hint", plugin.crates().placeholders(crate));
                return;
            }
            if (crate.preview()) {
                new PreviewMenu(plugin, crate, event.getPlayer()).open(event.getPlayer());
            }
            return;
        }
        var result = plugin.crates().open(event.getPlayer(), crate, block.getLocation());
        plugin.crates().report(event.getPlayer(), crate, result, block.getLocation());
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Crate crate = plugin.catalog().at(event.getBlock().getLocation());
        if (crate != null) {
            event.setCancelled(true);
            plugin.messages().send(event.getPlayer(), "admin.break-hint", plugin.crates().placeholders(crate));
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (plugin.crates().keyCrate(event.getItemInHand()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onCraft(PrepareItemCraftEvent event) {
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (plugin.crates().keyCrate(item) != null) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        plugin.crates().load(event.getPlayer().getUniqueId());
        var player = event.getPlayer();
        long delay = Math.max(1, plugin.settingsFile().getLong("opening.recover-delay-ticks", 100));
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            if (player.isOnline()) {
                plugin.crates().recover(player);
            }
        }, delay);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (plugin.getServer().getPlayer(event.getPlayer().getUniqueId()) == null) {
                plugin.crates().forget(event.getPlayer().getUniqueId());
                plugin.crates().forgetKeys(event.getPlayer().getUniqueId());
            }
        });
    }
}
