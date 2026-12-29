package dev.nexus.mines.event;

import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.CustomProgress;
import dev.nexus.mines.Mine;
import dev.nexus.mines.MineService;
import dev.nexus.mines.MineTable;
import dev.nexus.mines.NexusMines;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.ItemStack;

import java.util.Random;

public final class MineListener implements Listener {

    private final NexusMines plugin;
    private final MineService service;
    private final Random random = new Random();

    public MineListener(NexusMines plugin, MineService service) {
        this.plugin = plugin;
        this.service = service;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreakCheck(BlockBreakEvent e) {
        Block b = e.getBlock();
        Mine mine = service.mineAt(b);
        if (mine == null) {
            return;
        }
        Player p = e.getPlayer();
        if (mine.resetting) {
            e.setCancelled(true);
            plugin.messages().send(p, "break.resetting");
            return;
        }
        int need = service.required(mine, b.getType());
        if (need > service.tierOf(p) && !p.hasPermission("nexusmines.admin.bypass")) {
            e.setCancelled(true);
            plugin.messages().send(p, "break.tier", Placeholders.of("need", need));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreakCount(BlockBreakEvent e) {
        Block b = e.getBlock();
        Mine mine = service.mineAt(b);
        if (mine == null) {
            return;
        }
        service.counted(mine);
        MineTable t = service.tables().get(mine.table);
        if (t != null) {
            for (MineTable.Vein v : t.veins()) {
                if (v.block() == b.getType()) {
                    CustomProgress.fire(e.getPlayer(), "nexusmines:vein", 1, b.getLocation());
                    break;
                }
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!service.settings().blockPlacing() || e.getPlayer().hasPermission("nexusmines.admin.bypass")) {
            return;
        }
        if (service.mineAt(e.getBlockPlaced()) != null) {
            e.setCancelled(true);
            plugin.messages().send(e.getPlayer(), "place.denied");
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrops(BlockDropItemEvent e) {
        if (!service.boosted() || service.mineAt(e.getBlock()) == null) {
            return;
        }
        double mult = service.boostMultiplier();
        for (var drop : e.getItems()) {
            ItemStack s = drop.getItemStack();
            if (s.getType() == Material.COBBLESTONE || s.getType() == Material.COBBLED_DEEPSLATE || !s.getType().name().matches(".*(INGOT|DIAMOND|COAL|LAPIS|REDSTONE|EMERALD|QUARTZ|COPPER|RAW_|NUGGET|AMETHYST).*")) {
                continue;
            }
            double v = s.getAmount() * mult;
            int whole = (int) Math.floor(v);
            if (random.nextDouble() < v - whole) {
                whole++;
            }
            s.setAmount(Math.min(s.getMaxStackSize(), Math.max(1, whole)));
            drop.setItemStack(s);
        }
    }
}
