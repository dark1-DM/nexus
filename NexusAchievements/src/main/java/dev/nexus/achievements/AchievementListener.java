package dev.nexus.achievements;

import dev.nexus.core.progress.NexusProgressEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** Feeds the shared progress event into the service and loads/saves players. */
public final class AchievementListener implements Listener {

    private final AchievementService service;

    public AchievementListener(AchievementService service) {
        this.service = service;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onProgress(NexusProgressEvent e) {
        service.handle(e);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        service.load(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        service.unload(p.getUniqueId());
    }
}
