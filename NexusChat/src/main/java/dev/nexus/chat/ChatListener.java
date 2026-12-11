package dev.nexus.chat;

import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.stream.Collectors;

/** Takes over normal chat: filter, channel, audience, format. */
public final class ChatListener implements Listener {

    private final Plugin plugin;
    private final ChatService service;
    private volatile ChatRelay relay;

    public ChatListener(Plugin plugin, ChatService service) {
        this.plugin = plugin;
        this.service = service;
    }

    public void relay(ChatRelay relay) {
        this.relay = relay;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        service.forget(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChat(AsyncChatEvent event) {
        Player p = event.getPlayer();
        ChatSettings s = service.settings();
        String text = PlainTextComponentSerializer.plainText().serialize(event.message());
        ChatFilter.Outcome outcome = service.filter().check(p.getUniqueId(), text, s, p.hasPermission("nexuschat.links"), p.hasPermission("nexuschat.bypass"));
        switch (outcome.verdict()) {
            case BLOCKED_WORD -> {
                event.setCancelled(true);
                service.messages().send(p, "filter.word");
                return;
            }
            case BLOCKED_REPEAT -> {
                event.setCancelled(true);
                service.messages().send(p, "filter.repeat");
                return;
            }
            case BLOCKED_LINK -> {
                event.setCancelled(true);
                service.messages().send(p, "filter.link");
                return;
            }
            case CHANGED -> service.messages().send(p, "filter.changed");
            default -> { }
        }
        ChatChannel channel = service.active(p);
        List<Player> audience = service.audience(p, channel, plugin.getServer().getOnlinePlayers());
        event.viewers().removeIf(v -> v instanceof Player pl && !audience.contains(pl));
        Component body = service.body(p, outcome.text());
        event.message(body);
        event.renderer((source, display, message, viewer) ->
                service.render(source.getName(), channel, message, viewer instanceof Player pl ? pl : null));
        List<Player> pinged = service.mentioned(outcome.text(), audience.stream().filter(a -> !a.equals(p)).collect(Collectors.toList()));
        if (!pinged.isEmpty()) {
            plugin.getServer().getScheduler().runTask(plugin, () -> pinged.forEach(t -> t.playSound(t.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.6f)));
        }
        ChatRelay r = relay;
        if (r != null && channel.network()) {
            r.send(channel, p, outcome.text());
        }
    }
}
