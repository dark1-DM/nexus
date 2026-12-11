package dev.nexus.chat;

import dev.nexus.network.Message;
import dev.nexus.network.NetworkService;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.UUID;

/** Sends messages of {@code network: true} channels to the other servers and shows theirs here. */
public final class ChatRelay {

    private final Plugin plugin;
    private final ChatService service;
    private final NetworkService net;

    public ChatRelay(Plugin plugin, ChatService service, NetworkService net) {
        this.plugin = plugin;
        this.service = service;
        this.net = net;
    }

    public void start() {
        net.subscribe("chat.channel", true, (Message m) -> {
            if (m.from().equals(net.serverId())) {
                return;
            }
            String[] p = m.payload().split("\u0001", 4);
            if (p.length == 4) {
                deliver(p[0], p[1], p[2], p[3]);
            }
        });
    }

    public void stop() {
        net.unsubscribe("chat.channel");
    }

    public void send(ChatChannel channel, Player sender, String text) {
        String payload = channel.id() + "\u0001" + sender.getUniqueId() + "\u0001" + sender.getName() + "\u0001" + text;
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> net.publish("*", "chat.channel", payload));
    }

    /** Shows a message that came from another server to everybody here who may hear the channel. */
    void deliver(String channelId, String senderId, String senderName, String text) {
        var channel = service.channel(channelId);
        if (channel.isEmpty() || !channel.get().network()) {
            return;
        }
        UUID sender;
        try {
            sender = UUID.fromString(senderId);
        } catch (IllegalArgumentException e) {
            return;
        }
        Component body = service.body(null, text.length() > 256 ? text.substring(0, 256) : text);
        for (Player viewer : plugin.getServer().getOnlinePlayers()) {
            if (!service.canUse(viewer, channel.get()) || service.isHidden(viewer, channel.get().id()) || service.blocksBetween(viewer.getUniqueId(), sender)) {
                continue;
            }
            viewer.sendMessage(service.render(senderName, channel.get(), body, viewer));
        }
    }
}
