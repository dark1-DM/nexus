package dev.nexus.friends;

import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.util.UUID;

/** Loads the lists of a joining player, tells their online friends and reminds them of open requests. */
public final class FriendsListener implements Listener {

    private final Plugin plugin;
    private final FriendService service;
    private final MessageBundle messages;

    public FriendsListener(Plugin plugin, FriendService service, MessageBundle messages) {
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
            if (service.settings().notifyJoin()) {
                for (UUID f : service.friendsOf(p.getUniqueId())) {
                    Player friend = plugin.getServer().getPlayer(f);
                    if (friend != null) {
                        messages.send(friend, "info.friend-joined", Placeholders.of("player", p.getName()));
                    }
                }
            }
            long notBefore = System.currentTimeMillis() - service.settings().requestExpireDays() * 86_400_000L;
            service.store().requestsTo(p.getUniqueId(), notBefore).thenAccept(list -> {
                if (!list.isEmpty()) {
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        if (p.isOnline()) {
                            messages.send(p, "info.pending-requests", Placeholders.of("count", list.size()));
                        }
                    });
                }
            });
        }));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        if (service.settings().notifyJoin()) {
            for (UUID f : service.friendsOf(p.getUniqueId())) {
                Player friend = plugin.getServer().getPlayer(f);
                if (friend != null) {
                    messages.send(friend, "info.friend-left", Placeholders.of("player", p.getName()));
                }
            }
        }
        service.unload(p.getUniqueId());
    }
}
