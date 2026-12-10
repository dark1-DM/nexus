package dev.nexus.guilds;

import dev.nexus.network.Message;
import dev.nexus.network.NetworkService;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Keeps the guild caches of several servers equal, over the NexusNetwork bus. Every write marks the guild dirty; once a second the
 * dirty ids go out as one message and the other servers reload the guilds from the database. Guild chat is relayed the same way.
 * Only loaded when NexusNetwork is present.
 */
final class GuildSync {

    private final Plugin plugin;
    private final GuildService guilds;
    private final NetworkService net;
    private final Set<String> dirty = ConcurrentHashMap.newKeySet();
    private volatile boolean reloading;

    GuildSync(Plugin plugin, GuildService guilds, NetworkService net) {
        this.plugin = plugin;
        this.guilds = guilds;
        this.net = net;
    }

    void start() {
        guilds.repository().onChange(id -> dirty.add(id == null ? "*" : id.toString()));
        net.subscribe("guilds.changed", false, (Message m) -> {
            if (!m.from().equals(net.serverId())) {
                reload();
            }
        });
        net.subscribe("guilds.chat", true, (Message m) -> {
            if (m.from().equals(net.serverId())) {
                return;
            }
            String[] p = m.payload().split("\u0001", 4);
            if (p.length == 4) {
                try {
                    guilds.deliverRemoteChat(UUID.fromString(p[0]), p[1], p[2], p[3]);
                } catch (IllegalArgumentException ignored) {
                    // malformed id: drop
                }
            }
        });
        guilds.chatRelay((guild, body) -> plugin.getServer().getScheduler().runTaskAsynchronously(plugin,
                () -> net.publish("*", "guilds.chat", guild.id() + "\u0001" + body)));
        plugin.getServer().getScheduler().runTaskTimerAsynchronously(plugin, this::flush, 20L, 20L);
    }

    void stop() {
        net.unsubscribe("guilds.changed");
        net.unsubscribe("guilds.chat");
        guilds.chatRelay(null);
        guilds.repository().onChange(null);
    }

    void flush() {
        if (dirty.isEmpty()) {
            return;
        }
        String payload = String.join(",", dirty);
        dirty.clear();
        net.publish("*", "guilds.changed", payload);
    }

    void reload() {
        if (reloading) {
            return;
        }
        reloading = true;
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                var fresh = guilds.repository().loadAll();
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    guilds.refreshFrom(fresh);
                    reloading = false;
                });
            } catch (SQLException e) {
                reloading = false;
                plugin.getLogger().log(Level.WARNING, "Could not refresh guilds from the network: " + e.getMessage());
            }
        });
    }
}
