package dev.nexus.menus.studio;

import dev.nexus.menus.NexusMenus;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/** Drops a player's unsaved editor sessions when they leave. */
public final class StudioListener implements Listener {

    private final NexusMenus plugin;

    public StudioListener(NexusMenus plugin) {
        this.plugin = plugin;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        plugin.dropStudioSessions(event.getPlayer());
    }
}
