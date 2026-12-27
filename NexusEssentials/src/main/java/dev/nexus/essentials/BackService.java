package dev.nexus.essentials;

import dev.nexus.core.event.NexusTeleportEvent;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Remembers where each online player was before their last teleport or death. Main thread only. */
public final class BackService implements Listener {

    private record Point(Location location, boolean death) {
    }

    private final NexusEssentials plugin;
    private final Map<UUID, Point> points = new HashMap<>();

    BackService(NexusEssentials plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNexusTeleport(NexusTeleportEvent event) {
        remember(event.getPlayer(), event.getPlayer().getLocation(), false);
    }

    /** Vanilla /tp. Teleports by plugins that aren't Nexus teleports are left alone (arenas, portals, ...). */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        if (event.getCause() == PlayerTeleportEvent.TeleportCause.COMMAND) {
            remember(event.getPlayer(), event.getFrom(), false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (player.hasPermission("nexusessentials.back.death") && remember(player, player.getLocation(), true)
                && player.hasPermission("nexusessentials.command.back")) {
            plugin.messages().send(player, "back.death-hint");
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        points.remove(event.getPlayer().getUniqueId());
    }

    private boolean remember(Player player, Location location, boolean death) {
        if (location == null || location.getWorld() == null) {
            return false;
        }
        for (String prefix : plugin.settingsFile().getStringList("back.excluded-world-prefixes")) {
            if (!prefix.isEmpty() && location.getWorld().getName().startsWith(prefix)) {
                return false;
            }
        }
        points.put(player.getUniqueId(), new Point(location.clone(), death));
        return true;
    }

    public void back(Player player) {
        Point point = points.get(player.getUniqueId());
        if (point == null) {
            plugin.messages().send(player, "back.none");
        } else if (point.death() && !player.hasPermission("nexusessentials.back.death")) {
            plugin.messages().send(player, "back.no-death");
        } else {
            plugin.nexus().teleports().teleport(player, point.location(), "back");
        }
    }

    /** The remembered place, or null. */
    public Location point(UUID player) {
        Point point = points.get(player);
        return point == null ? null : point.location().clone();
    }
}
