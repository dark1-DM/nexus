package dev.nexus.mentors;

import dev.nexus.core.progress.NexusProgressEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

/** Loads the pairs of a joining player, feeds progress of mentees to the milestones. */
public final class MentorListener implements Listener {

    private final Plugin plugin;
    private final MentorService service;

    public MentorListener(Plugin plugin, MentorService service) {
        this.plugin = plugin;
        this.service = service;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        service.load(p);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        service.unload(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onProgress(NexusProgressEvent e) {
        if (e.playerPlaced()) {
            return;
        }
        service.progress(e.player(), e.type(), e.key(), e.amount());
    }
}
