package dev.nexus.bosses;

import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;

import java.util.List;
import java.util.Map;

/**
 * Announces boss news server-wide. With NexusNotifications installed the news goes through its category (so players can mute it);
 * without it, a plain chat broadcast is used. A NexusDiscord channel gets the same text when one is configured.
 */
final class PluginAnnouncer implements Announcer {

    private final MessageBundle messages;
    private final boolean broadcastSpawn;
    private final boolean broadcastKill;
    private final int top;
    private final NotificationsHook notifications;
    private final DiscordHook discord;

    PluginAnnouncer(MessageBundle messages, boolean broadcastSpawn, boolean broadcastKill, int top, NotificationsHook notifications, DiscordHook discord) {
        this.messages = messages;
        this.broadcastSpawn = broadcastSpawn;
        this.broadcastKill = broadcastKill;
        this.top = top;
        this.notifications = notifications;
        this.discord = discord;
    }

    @Override
    public void spawned(BossDefinition def, String where) {
        if (broadcastSpawn) {
            publish("announce.spawn", def, Map.of("where", where));
        }
    }

    @Override
    public void killed(BossDefinition def, List<Ranking.Entry> entries, long durationMs) {
        if (!broadcastKill) {
            return;
        }
        StringBuilder names = new StringBuilder();
        for (Ranking.Entry e : entries.stream().filter(e -> e.rank() > 0).limit(top).toList()) {
            if (names.length() > 0) {
                names.append(", ");
            }
            names.append(e.rank()).append(". ").append(e.name());
        }
        publish("announce.kill", def, Map.of("top", names.length() == 0 ? "nobody qualified" : names.toString(),
                "time", durationMs / 60_000 + "m " + durationMs / 1000 % 60 + "s"));
    }

    private void publish(String key, BossDefinition def, Map<String, String> values) {
        Placeholders ph = Placeholders.create().parsed("boss", def.display());
        String line = messages.raw(key).isEmpty() ? "" : messages.raw(key).getFirst();
        line = line.replace("<prefix>", "").replace("<boss>", def.display());
        for (var e : values.entrySet()) {
            ph.add(e.getKey(), e.getValue());
            line = line.replace("<" + e.getKey() + ">", e.getValue());
        }
        if (notifications != null) {
            notifications.broadcast(line);
        } else {
            messages.broadcast(key, ph);
        }
        if (discord != null) {
            discord.post(line.replaceAll("<[^>]*>", ""));
        }
    }
}
