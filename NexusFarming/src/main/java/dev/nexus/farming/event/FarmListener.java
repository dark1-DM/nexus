package dev.nexus.farming.event;

import dev.nexus.farming.CropDef;
import dev.nexus.farming.Device;
import dev.nexus.farming.FarmService;
import dev.nexus.farming.Fertiliser;
import dev.nexus.farming.NexusFarming;
import dev.nexus.farming.Plot;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFertilizeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.List;

public final class FarmListener implements Listener {

    private final NexusFarming plugin;
    private final FarmService service;

    public FarmListener(NexusFarming plugin, FarmService service) {
        this.plugin = plugin;
        this.service = service;
    }

    private boolean tracked(Block b) {
        return service.plotAt(b) != null || service.deviceAt(b) != null;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        ItemStack hand = e.getItemInHand();
        String seed = service.seedOf(hand);
        Player p = e.getPlayer();
        if (seed != null) {
            CropDef def = service.crop(seed);
            if (def == null || !p.hasPermission("nexusfarming.use")) {
                e.setCancelled(true);
                return;
            }
            FarmService.PlantResult r = service.plant(p.getUniqueId(), e.getBlockPlaced(), def);
            if (r != FarmService.PlantResult.OK) {
                e.setCancelled(true);
                plugin.messages().send(p, "plant." + r.name().toLowerCase());
            }
            return;
        }
        String dev = service.deviceOf(hand);
        if (dev != null) {
            Device type = service.devices().get(dev);
            if (type == null || !p.hasPermission("nexusfarming.use")) {
                e.setCancelled(true);
                return;
            }
            int max = plugin.settingsFile().getInt("limits.devices-per-player", 10);
            if (!p.hasPermission("nexusfarming.admin.bypass") && service.devicesOf(p.getUniqueId()) >= max) {
                e.setCancelled(true);
                plugin.messages().send(p, "device.limit");
                return;
            }
            if (!service.addDevice(p.getUniqueId(), e.getBlockPlaced(), type)) {
                e.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        FarmService.DeviceInst dev = service.deviceAt(b);
        if (dev != null) {
            e.setDropItems(false);
            service.removeDevice(b);
            if (e.getPlayer().getGameMode() != GameMode.CREATIVE) {
                b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.5, 0.5), service.device(dev.type(), 1));
            }
            return;
        }
        Plot plot = service.plotAt(b);
        if (plot == null) {
            return;
        }
        CropDef def = service.crop(plot.crop);
        Player p = e.getPlayer();
        e.setDropItems(false);
        e.setExpToDrop(0);
        if (def == null || p.getGameMode() == GameMode.CREATIVE) {
            service.drop(plot);
            return;
        }
        if (!service.ready(plot)) {
            service.drop(plot);
            if (service.settings().returnSeed()) {
                b.getWorld().dropItemNaturally(b.getLocation().add(0.5, 0.3, 0.5), service.seedBack(def));
            }
            return;
        }
        List<ItemStack> items = service.harvest(p, b, plot);
        if (items.isEmpty()) {
            e.setCancelled(true);
            return;
        }
        var at = b.getLocation().add(0.5, 0.3, 0.5);
        for (ItemStack i : items) {
            if (service.settings().dropNaturally()) {
                b.getWorld().dropItemNaturally(at, i);
            } else {
                p.getInventory().addItem(i).values().forEach(rest -> b.getWorld().dropItemNaturally(at, rest));
            }
        }
        if (service.settings().replant()) {
            org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> service.replant(p.getUniqueId(), b, def));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onGrow(BlockGrowEvent e) {
        if (service.plotAt(e.getBlock()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBoneMeal(BlockFertilizeEvent e) {
        if (!service.settings().allowBoneMeal() && service.plotAt(e.getBlock()) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        if (tracked(e.getToBlock())) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent e) {
        for (Block b : e.getBlocks()) {
            if (tracked(b) || service.plotAt(b.getRelative(0, 1, 0)) != null) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent e) {
        for (Block b : e.getBlocks()) {
            if (tracked(b) || service.plotAt(b.getRelative(0, 1, 0)) != null) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> tracked(b) || service.plotAt(b.getRelative(0, 1, 0)) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> tracked(b) || service.plotAt(b.getRelative(0, 1, 0)) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent e) {
        Block b = e.getBlock();
        if (b.getType() == Material.FARMLAND && service.plotAt(b.getRelative(0, 1, 0)) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null) {
            return;
        }
        if (e.getAction() == Action.PHYSICAL) {
            if (b.getType() == Material.FARMLAND && service.plotAt(b.getRelative(0, 1, 0)) != null) {
                e.setUseInteractedBlock(Event.Result.DENY);
                e.setCancelled(true);
            }
            return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.useInteractedBlock() == Event.Result.DENY) {
            return;
        }
        ItemStack hand = e.getItem();
        String fid = hand == null ? null : service.fertiliserOf(hand);
        if (fid == null) {
            return;
        }
        e.setCancelled(true);
        Plot plot = service.plotAt(b);
        Fertiliser f = service.fertilisers().get(fid);
        Player p = e.getPlayer();
        if (plot == null || f == null) {
            plugin.messages().send(p, "fertiliser.no-crop");
            return;
        }
        if (!service.fertilise(plot, f)) {
            plugin.messages().send(p, "fertiliser.maxed");
            return;
        }
        if (p.getGameMode() != GameMode.CREATIVE) {
            hand.setAmount(hand.getAmount() - 1);
        }
        plugin.messages().send(p, "fertiliser.applied", dev.nexus.core.message.Placeholders.of("name", f.name()));
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent e) {
        var w = e.getWorld();
        int cx = e.getChunk().getX();
        int cz = e.getChunk().getZ();
        org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> service.chunkLoaded(w, cx, cz));
    }
}
