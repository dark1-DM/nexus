package dev.nexus.graves;

import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.graves.menu.GraveMenu;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Turns deaths into graves and guards the grave blocks. */
public final class GraveListener implements Listener {

    private final NexusGraves plugin;
    private final GraveService service;
    private final MessageBundle messages;

    public GraveListener(NexusGraves plugin, GraveService service, MessageBundle messages) {
        this.plugin = plugin;
        this.service = service;
        this.messages = messages;
    }

    // MONITOR on purpose: a HIGH or HIGHEST listener (duels, region plugins) may still keep the inventory.
    // Taking the drops before that decision would leave the player with the items and the grave with a copy.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        GraveSettings s = service.settings();
        if (e.getKeepInventory() || !p.hasPermission("nexusgraves.use") || s.disabledWorlds().contains(p.getWorld().getName())) {
            return;
        }
        Player killer = p.getKiller();
        if (killer == null && e.getDamageSource().getCausingEntity() instanceof Player causing) {
            killer = causing;
        }
        if (killer != null && !killer.equals(p) && !s.pvpGraves()) {
            return;
        }
        List<ItemStack> drops = new ArrayList<>(e.getDrops());
        int xp = e.getDroppedExp();
        Location where = p.getLocation();
        Optional<Grave> grave = service.create(p, drops, xp, killer == null ? null : killer.getUniqueId(), where);
        if (grave.isEmpty()) {
            return;
        }
        e.getDrops().clear();
        e.setDroppedExp(0);
        Grave g = grave.get();
        messages.send(p, "info.created", Placeholders.of("x", g.x(), "y", g.y(), "z", g.z()).add("world", g.worldName()).add("ref", g.ref()));
    }

    @EventHandler
    public void onChunk(ChunkLoadEvent e) {
        service.onChunkLoad(e.getChunk());
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getClickedBlock() == null || e.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Optional<Grave> g = service.at(e.getClickedBlock());
        if (g.isEmpty()) {
            return;
        }
        e.setCancelled(true);
        Player p = e.getPlayer();
        GraveService.Access a = service.access(p, g.get());
        if (a == GraveService.Access.DENIED) {
            messages.send(p, "error.not-yours", Placeholders.of("player", g.get().ownerName()));
            return;
        }
        new GraveMenu(plugin, g.get(), null).open(p);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onBreak(BlockBreakEvent e) {
        if (service.isMarker(e.getBlock())) {
            e.setCancelled(true);
            messages.send(e.getPlayer(), "error.no-break");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlace(BlockPlaceEvent e) {
        if (service.isMarker(e.getBlockPlaced())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(service::isMarker);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(service::isMarker);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent e) {
        if (service.isMarker(e.getBlock())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) {
            if (service.isMarker(b)) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) {
            if (service.isMarker(b)) {
                e.setCancelled(true);
                return;
            }
        }
    }
}
