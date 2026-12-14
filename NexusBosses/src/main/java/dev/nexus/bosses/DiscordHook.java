package dev.nexus.bosses;

import dev.nexus.discord.DiscordMessage;
import dev.nexus.discord.NexusDiscord;
import org.bukkit.plugin.Plugin;

/** Posts boss news to a NexusDiscord channel. Only created when that plugin is running. */
final class DiscordHook {

    private final NexusDiscord discord;
    private final String channel;

    private DiscordHook(NexusDiscord discord, String channel) {
        this.discord = discord;
        this.channel = channel;
    }

    static DiscordHook create(Plugin host, String channel) {
        if (channel == null || channel.isBlank() || !(host.getServer().getPluginManager().getPlugin("NexusDiscord") instanceof NexusDiscord d)) {
            return null;
        }
        return new DiscordHook(d, channel);
    }

    void post(String text) {
        var service = discord.discord();
        if (service != null) {
            service.send(channel, new DiscordMessage(text, null, null, null));
        }
    }
}
