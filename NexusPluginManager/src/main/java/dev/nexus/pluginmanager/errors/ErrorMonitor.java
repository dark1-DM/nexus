package dev.nexus.pluginmanager.errors;

import dev.nexus.pluginmanager.NexusPluginManager;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.event.server.PluginEnableEvent;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Owns the error collector, the log capture, the database storage and the one repeating task of the error monitor.
 * <p>
 * What runs: (1) a log appender that calls the collector for WARN and more severe entries; (2) a repeating task
 * every {@code errors.flush-seconds} seconds that writes changed groups to the database (and does nothing when
 * nothing changed); (3) event handlers that rebuild the plugin-to-package index when a plugin is enabled or disabled.
 */
public final class ErrorMonitor implements Listener {

    private final NexusPluginManager plugin;
    private ErrorCollector collector;
    private ErrorRepository repository;
    private Log4jCapture capture;
    private BukkitTask flushTask;

    public ErrorMonitor(NexusPluginManager plugin) {
        this.plugin = plugin;
    }

    /** Starts the monitor if {@code errors.enabled} is true; returns whether it is running. */
    public boolean start() {
        ConfigurationSection config = plugin.settings().getSection("errors");
        if (config != null && !config.getBoolean("enabled", true)) {
            return false;
        }
        int maxGroups = config == null ? 500 : config.getInt("max-groups", 500);
        collector = new ErrorCollector(new Attributor(plugin.scanner().scanPlugins()), maxGroups, System::currentTimeMillis);
        try {
            repository = new ErrorRepository(plugin.nexus().database(), String.valueOf(plugin.getServer().getPort()));
            int keepDays = config == null ? 14 : config.getInt("keep-days", 14);
            repository.deleteOlderThan(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(Math.max(1, keepDays)))
                    .thenCompose(removed -> repository.load())
                    .thenAccept(groups -> groups.forEach(collector::restore))
                    .exceptionally(e -> {
                        plugin.getLogger().warning("Could not load stored errors: " + e.getMessage());
                        return null;
                    });
        } catch (SQLException e) {
            repository = null;
            plugin.getLogger().warning("Error storage is unavailable (" + e.getMessage() + "); errors are only kept until restart.");
        }
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        capture = new Log4jCapture(collector, plugin.getLogger().getName());
        capture.install();
        long period = Math.max(5, config == null ? 30 : config.getInt("flush-seconds", 30)) * 20L;
        flushTask = plugin.getServer().getScheduler().runTaskTimerAsynchronously(plugin, this::flush, period, period);
        return true;
    }

    /** Stops capturing, writes what is pending and cancels the task. */
    public void stop() {
        if (capture != null) {
            capture.close();
            capture = null;
        }
        if (flushTask != null) {
            flushTask.cancel();
            flushTask = null;
        }
        org.bukkit.event.HandlerList.unregisterAll(this);
        if (collector != null && repository != null) {
            try {
                repository.save(collector.takeDirty()).get(3, TimeUnit.SECONDS);
            } catch (Exception e) {
                plugin.getLogger().warning("Could not write recorded errors on shutdown: " + e.getMessage());
            }
        }
    }

    /** Writes changed groups to the database. */
    public void flush() {
        if (collector == null || repository == null) {
            return;
        }
        List<ErrorGroup> dirty = collector.takeDirty();
        if (!dirty.isEmpty()) {
            repository.save(dirty).exceptionally(e -> {
                plugin.getLogger().warning("Could not store errors: " + e.getMessage());
                return null;
            });
        }
    }

    /** Removes recorded groups of one plugin (null for all), in memory and in storage; returns how many. */
    public int clear(String pluginName) {
        int removed = collector.clear(pluginName).size();
        if (repository != null) {
            repository.delete(pluginName);
        }
        return removed;
    }

    public ErrorCollector collector() {
        return collector;
    }

    public boolean running() {
        return capture != null && capture.installed();
    }

    @EventHandler
    public void onEnable(PluginEnableEvent event) {
        refreshAttributor();
    }

    @EventHandler
    public void onDisable(PluginDisableEvent event) {
        refreshAttributor();
    }

    private void refreshAttributor() {
        collector.attributor(new Attributor(plugin.scanner().scanPlugins()));
    }
}
