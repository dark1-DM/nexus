package dev.nexus.discord;

import dev.nexus.discord.transport.Transport;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.scheduler.BukkitTask;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Keeps one status message per channel up to date by editing it. The message id is kept in data.yml, so the same
 * message is edited after a restart; if it was deleted a new one is posted.
 */
public final class StatusUpdater {

    private final NexusDiscord plugin;
    private final File dataFile;
    private final YamlConfiguration data;
    private BukkitTask task;
    private volatile boolean busy;

    public StatusUpdater(NexusDiscord plugin) {
        this.plugin = plugin;
        this.dataFile = new File(plugin.getDataFolder(), "data.yml");
        this.data = YamlConfiguration.loadConfiguration(dataFile);
    }

    public void start() {
        stop();
        if (!plugin.settingsFile().getBoolean("status.enabled", false)) {
            return;
        }
        long period = Math.max(10, plugin.settingsFile().getInt("status.update-seconds", 60)) * 20L;
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::update, 40L, period);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /** Builds the status values (main thread). */
    Formats.Values values() {
        return plugin.discord().base().raw("tps", ServerInfo.tps())
                .raw("uptime", plugin.nexus().time().formatMillis(ServerInfo.uptimeMillis()))
                .raw("version", Formats.escape(ServerInfo.version()))
                .raw("players", ServerInfo.players(plugin.settingsFile().getInt("status.max-names", 20)));
    }

    /** Posts or edits the status message now. Completes when Discord answered. */
    public CompletableFuture<String> update() {
        if (busy) {
            return CompletableFuture.completedFuture(null);
        }
        return publish("status");
    }

    /** Switches the status message to the offline format (used when the server stops). */
    public void offline(long waitMillis) {
        if (!plugin.settingsFile().getBoolean("status.enabled", false)) {
            return;
        }
        try {
            publish("status-offline").get(waitMillis, TimeUnit.MILLISECONDS);
        } catch (Exception ignored) {
            // the server is stopping; nothing more to do
        }
    }

    private CompletableFuture<String> publish(String format) {
        String channel = plugin.settingsFile().getString("status.channel", "status");
        Target target = plugin.discord().target(channel);
        Transport transport = plugin.discord().transportFor(target);
        DiscordMessage message = plugin.formats().render(format, values());
        if (transport == null || message == null) {
            return CompletableFuture.completedFuture(null);
        }
        String key = "status." + channel + "." + transport.name();
        String id;
        synchronized (data) {
            id = data.getString(key);
        }
        busy = true;
        CompletableFuture<String> result;
        if (id == null || id.isBlank()) {
            result = transport.send(target, message);
        } else {
            result = transport.edit(target, id, message)
                    .thenCompose(ok -> ok ? CompletableFuture.completedFuture(id) : transport.send(target, message));
        }
        return result.whenComplete((newId, error) -> {
            busy = false;
            if (error == null && newId != null && !newId.equals(id)) {
                synchronized (data) {
                    data.set(key, newId);
                    try {
                        data.save(dataFile);
                    } catch (IOException e) {
                        plugin.getLogger().warning("Could not save data.yml: " + e.getMessage());
                    }
                }
            }
        });
    }

    /** The stored message id for a channel and transport (for tests and /ndiscord status). */
    public String messageId(String channel, String transport) {
        synchronized (data) {
            return data.getString("status." + channel + "." + transport);
        }
    }
}
