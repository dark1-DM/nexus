package dev.nexus.world.listener;

import dev.nexus.core.message.Placeholders;
import dev.nexus.world.NexusWorld;
import dev.nexus.world.select.Selection;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;

/** The selection wand: left-click = corner 1, right-click = corner 2, sneak + right-click = add a polygon point. */
public final class WandListener implements Listener {

    private final NexusWorld plugin;

    public WandListener(NexusWorld plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onWand(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND || !plugin.isWand(e.getItem()) || e.getClickedBlock() == null) {
            return;
        }
        Player p = e.getPlayer();
        if (!plugin.nexus().permissions().has(p, "nexusworld.wand")) {
            return;
        }
        e.setCancelled(true);
        Block b = e.getClickedBlock();
        Selection sel = plugin.selection(p);
        String world = b.getWorld().getName();
        Placeholders ph = Placeholders.of("x", b.getX(), "y", b.getY(), "z", b.getZ());
        if (e.getAction() == Action.LEFT_CLICK_BLOCK) {
            sel.pos1(world, b.getX(), b.getY(), b.getZ());
            plugin.messages().send(p, "wand.pos1", ph);
        } else if (e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            if (p.isSneaking()) {
                int n = sel.addPoint(world, b.getX(), b.getZ());
                plugin.messages().send(p, "wand.point", ph.add("count", n));
            } else {
                sel.pos2(world, b.getX(), b.getY(), b.getZ());
                plugin.messages().send(p, "wand.pos2", ph);
            }
        }
    }
}
