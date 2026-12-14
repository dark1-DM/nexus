package dev.nexus.relationships;

import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

/** Loads the relationship of a joining player and tells the partner. */
public final class RelListener implements Listener {

    private final Plugin plugin;
    private final RelService service;
    private final MessageBundle messages;

    public RelListener(Plugin plugin, RelService service, MessageBundle messages) {
        this.plugin = plugin;
        this.service = service;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        service.load(p.getUniqueId()).thenRun(() -> plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!p.isOnline()) {
                return;
            }
            service.partnerOf(p.getUniqueId()).map(plugin.getServer()::getPlayer).ifPresent(partner -> {
                messages.send(partner, "info.partner-joined", Placeholders.of("player", p.getName()));
                service.load(partner.getUniqueId());
            });
            long notBefore = System.currentTimeMillis() - service.settings().proposalHours() * 3_600_000L;
            service.store().proposalsTo(p.getUniqueId(), notBefore).thenAccept(list -> {
                if (!list.isEmpty()) {
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        if (p.isOnline()) {
                            messages.send(p, "info.pending", Placeholders.of("count", list.size()));
                        }
                    });
                }
            });
        }));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        service.unload(e.getPlayer().getUniqueId());
    }
}
