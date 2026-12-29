package dev.nexus.alchemy.event;

import dev.nexus.core.event.StationUseEvent;
import dev.nexus.alchemy.AlchemyService;
import dev.nexus.alchemy.Defs;
import dev.nexus.alchemy.NexusAlchemy;
import dev.nexus.alchemy.Station;
import dev.nexus.core.message.Placeholders;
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
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.util.List;

public final class AlchemyListener implements Listener {

    private final NexusAlchemy plugin;
    private final AlchemyService service;

    public AlchemyListener(NexusAlchemy plugin, AlchemyService service) {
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
        if (!p.hasPermission("nexusalchemy.use") || (!p.hasPermission("nexusalchemy.admin.bypass") && service.stationsOf(p.getUniqueId()) >= service.settings().stationsPerPlayer())) {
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
        Block b = e.getClickedBlock();
        if (b == null || e.getAction() != Action.RIGHT_CLICK_BLOCK || e.getHand() != EquipmentSlot.HAND || e.useInteractedBlock() == Event.Result.DENY) {
            return;
        }
        Station s = service.stationAt(b);
        if (s == null) {
            return;
        }
        Player p = e.getPlayer();
        if (p.isSneaking() && p.getInventory().getItemInMainHand().getType() == Material.AIR && s.kind == Station.Kind.BARREL && s.state == Station.State.IDLE) {
            return;
        }
        e.setCancelled(true);
        if (!p.hasPermission("nexusalchemy.use") || !new StationUseEvent(p, b).callEvent()) {
            return;
        }
        ItemStack hand = p.getInventory().getItemInMainHand();
        if (s.kind == Station.Kind.CAULDRON) {
            cauldron(p, s, hand);
        } else {
            barrel(p, s, hand);
        }
    }

    private void cauldron(Player p, Station s, ItemStack hand) {
        switch (s.state) {
            case BREWING -> plugin.messages().send(p, "cauldron.brewing", Placeholders.of("seconds", Math.max(0, (s.readyAt - System.currentTimeMillis()) / 1000)));
            case READY -> {
                if (hand.getType() != Material.GLASS_BOTTLE) {
                    plugin.messages().send(p, "cauldron.ready", Placeholders.of("count", s.outputs));
                    return;
                }
                ItemStack flask = service.takeFlask(p, s);
                if (flask == null) {
                    plugin.messages().send(p, "cauldron.empty");
                    return;
                }
                hand.setAmount(hand.getAmount() - 1);
                p.getInventory().addItem(flask).values().forEach(rest -> p.getWorld().dropItemNaturally(p.getLocation(), rest));
                plugin.messages().send(p, "cauldron.filled");
            }
            default -> {
                if (hand.getType() == Material.AIR) {
                    if (p.isSneaking()) {
                        List<ItemStack> back = service.emptyCauldron(s);
                        back.forEach(i -> p.getInventory().addItem(i).values().forEach(rest -> p.getWorld().dropItemNaturally(p.getLocation(), rest)));
                        plugin.messages().send(p, "cauldron.emptied", Placeholders.of("count", back.size()));
                    } else {
                        plugin.messages().send(p, "cauldron.contents", Placeholders.of("count", s.contents.size(), "max", service.settings().maxContents()));
                    }
                    return;
                }
                AlchemyService.Add r = service.add(p, s, hand);
                plugin.messages().send(p, "cauldron.add." + r.name().toLowerCase(), Placeholders.of("count", s.contents.size(), "max", service.settings().maxContents()));
            }
        }
    }

    private void barrel(Player p, Station s, ItemStack hand) {
        switch (s.state) {
            case IDLE -> {
                if (hand.getType() == Material.AIR) {
                    plugin.messages().send(p, "barrel.empty");
                    return;
                }
                ItemStack one = hand.clone();
                one.setAmount(1);
                if (service.age(s, one)) {
                    hand.setAmount(hand.getAmount() - 1);
                    plugin.messages().send(p, "barrel.started");
                } else {
                    plugin.messages().send(p, "barrel.cannot");
                }
            }
            case AGING -> {
                if (p.isSneaking()) {
                    ItemStack back = service.collect(s, true);
                    if (back != null) {
                        p.getInventory().addItem(back).values().forEach(rest -> p.getWorld().dropItemNaturally(p.getLocation(), rest));
                        plugin.messages().send(p, "barrel.early");
                    }
                } else {
                    plugin.messages().send(p, "barrel.aging", Placeholders.of("seconds", Math.max(0, (s.readyAt - System.currentTimeMillis()) / 1000)));
                }
            }
            case DONE -> {
                ItemStack out = service.collect(s, false);
                if (out != null) {
                    p.getInventory().addItem(out).values().forEach(rest -> p.getWorld().dropItemNaturally(p.getLocation(), rest));
                    plugin.messages().send(p, "barrel.done");
                }
            }
            default -> {
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent e) {
        ItemStack item = e.getItem();
        if (service.potionOf(item) == null) {
            return;
        }
        Player p = e.getPlayer();
        AlchemyService.Drink r = service.drink(p, item);
        if (r != AlchemyService.Drink.OK) {
            e.setCancelled(true);
            plugin.messages().send(p, "drink." + r.name().toLowerCase());
            return;
        }
        e.setReplacement(service.afterDose(item));
        Defs.PotionDef pd = service.potions().get(service.potionOf(item));
        plugin.messages().send(p, "drink.ok", Placeholders.of("name", pd == null ? "" : pd.name(), "left", Math.max(0, service.dosesOf(item) - 1)));
    }

    @EventHandler(ignoreCancelled = true)
    public void onHopper(InventoryMoveItemEvent e) {
        for (var inv : new org.bukkit.inventory.Inventory[]{e.getDestination(), e.getSource()}) {
            if (inv.getLocation() != null && service.stationAt(inv.getLocation().getBlock()) != null) {
                e.setCancelled(true);
                return;
            }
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
