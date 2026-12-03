package dev.nexus.claims.listener;

import dev.nexus.claims.Claim;
import dev.nexus.claims.NexusClaims;
import dev.nexus.core.message.Placeholders;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;

/** Tells players when they walk (or teleport) into or out of a claim. */
public final class BorderListener implements Listener {

    private final NexusClaims plugin;

    public BorderListener(NexusClaims plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (!plugin.claims().settings().enterMessages() || to.getWorld() == null) {
            return;
        }
        if (from.getWorld() == to.getWorld()
                && (from.getBlockX() >> 4) == (to.getBlockX() >> 4) && (from.getBlockZ() >> 4) == (to.getBlockZ() >> 4)) {
            return;
        }
        Claim before = from.getWorld() == null ? null : plugin.claims().claimAt(from);
        Claim after = plugin.claims().claimAt(to);
        if (before == after) {
            return;
        }
        Player p = event.getPlayer();
        if (after != null) {
            show(p, after.isOwnedBy(p.getUniqueId()) ? "border.enter-own" : "border.enter", after);
        } else {
            show(p, "border.leave", before);
        }
    }

    private void show(Player p, String key, Claim c) {
        Placeholders ph = Placeholders.of("claim", c.name(), "owner", plugin.ownerName(c));
        String mode = plugin.settingsFile().getString("visuals.enter-leave-display", "actionbar");
        if (mode.equalsIgnoreCase("chat")) {
            plugin.messages().send(p, key, ph);
        } else {
            p.sendActionBar(plugin.messages().get(key, ph, p));
        }
    }
}
