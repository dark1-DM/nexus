package dev.nexus.cooking.event;

import dev.nexus.core.event.StationUseEvent;
import dev.nexus.cooking.CookingService;
import dev.nexus.cooking.NexusCooking;
import dev.nexus.cooking.Station;
import dev.nexus.core.message.Placeholders;
import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.List;

public final class CookingListener implements Listener {

    private final NexusCooking plugin;
    private final CookingService service;

    public CookingListener(NexusCooking plugin, CookingService service) {
        this.plugin = plugin;
        this.service = service;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Station.Kind kind = service.stationKindOf(e.getItemInHand());
        if (kind == null) {
            return;
        }
        Player p = e.getPlayer();
        if (!p.hasPermission("nexuscooking.use") || (!p.hasPermission("nexuscooking.admin.bypass") && service.stationsOf(p.getUniqueId()) >= service.settings().stationsPerPlayer())) {
            e.setCancelled(true);
            plugin.messages().send(p, "station.limit");
            return;
        }
        if (service.place(p.getUniqueId(), e.getBlockPlaced(), kind) == null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Station s = service.stationAt(e.getBlock());
        if (s == null) {
            return;
        }
        e.setDropItems(false);
        List<ItemStack> held = service.remove(s);
        if (held == null) {
            e.setCancelled(true);
            return;
        }
        if (e.getPlayer().getGameMode() == GameMode.CREATIVE) {
            return;
        }
        var at = e.getBlock().getLocation().add(0.5, 0.5, 0.5);
        at.getWorld().dropItemNaturally(at, service.stationItem(s.kind, 1));
        for (ItemStack i : held) {
            at.getWorld().dropItemNaturally(at, i);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Player p = e.getPlayer();
        ItemStack hand = p.getInventory().getItemInMainHand();
        if ((e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK) && service.bookOf(hand) != null) {
            Block clicked = e.getClickedBlock();
            if (clicked == null || service.stationAt(clicked) == null) {
                e.setCancelled(true);
                int n = service.readBook(p, hand);
                plugin.messages().send(p, n > 0 ? "book.learned" : "book.known", Placeholders.of("count", Math.max(0, n)));
                return;
            }
        }
        Block b = e.getClickedBlock();
        // Air clicks always report the block side as denied, so this check only belongs to the block path.
        if (b == null || e.getAction() != Action.RIGHT_CLICK_BLOCK || e.useInteractedBlock() == Event.Result.DENY) {
            return;
        }
        Station s = service.stationAt(b);
        if (s == null) {
            return;
        }
        e.setCancelled(true);
        if (!p.hasPermission("nexuscooking.use") || !new StationUseEvent(p, b).callEvent()) {
            return;
        }
        switch (s.state) {
            case COOKING -> plugin.messages().send(p, "station.cooking", Placeholders.of("seconds", Math.max(0, (s.readyAt - System.currentTimeMillis()) / 1000)));
            case READY -> {
                boolean feast = s.feast;
                ItemStack dish = service.collect(p, s);
                if (dish == null) {
                    plugin.messages().send(p, "station.empty");
                    return;
                }
                p.getInventory().addItem(dish).values().forEach(rest -> p.getWorld().dropItemNaturally(p.getLocation(), rest));
                plugin.messages().send(p, feast ? "station.served" : "station.collected", Placeholders.of("left", s.outputs));
            }
            default -> {
                if (hand.getType().isAir()) {
                    if (p.isSneaking()) {
                        List<ItemStack> back = service.emptyStation(s);
                        back.forEach(i -> p.getInventory().addItem(i).values().forEach(rest -> p.getWorld().dropItemNaturally(p.getLocation(), rest)));
                        plugin.messages().send(p, "station.emptied", Placeholders.of("count", back.size()));
                    } else {
                        plugin.messages().send(p, "station.contents", Placeholders.of("count", s.contents.size(), "max", service.settings().maxContents()));
                    }
                    return;
                }
                CookingService.Add r = service.add(p, s, hand);
                plugin.messages().send(p, "station.add." + r.name().toLowerCase(), Placeholders.of("count", s.contents.size(), "max", service.settings().maxContents()));
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEat(PlayerItemConsumeEvent e) {
        if (service.dishOf(e.getItem()) == null) {
            return;
        }
        CookingService.Eat r = service.eat(e.getPlayer(), e.getItem());
        if (r == CookingService.Eat.CAPPED || r == CookingService.Eat.COOLDOWN) {
            plugin.messages().send(e.getPlayer(), "eat." + r.name().toLowerCase());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> service.stationAt(b) != null)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPistonBack(BlockPistonRetractEvent e) {
        if (e.getBlocks().stream().anyMatch(b -> service.stationAt(b) != null)) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> service.stationAt(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> service.stationAt(b) != null);
    }
}
