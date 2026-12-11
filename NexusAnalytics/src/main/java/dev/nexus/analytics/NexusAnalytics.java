package dev.nexus.analytics;

import dev.nexus.analytics.command.AnalyticsCommands;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;

/** NexusAnalytics: sessions, concurrent players, new players and retention, TPS and memory samples, plugin counters, reports. */
public class NexusAnalytics extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private AnalyticsService service;
    private final List<BukkitTask> tasks = new ArrayList<>();

    @Override
    public void onEnable() {
        for (String dependency : getPluginMeta().getPluginDependencies()) {
            if (!getServer().getPluginManager().isPluginEnabled(dependency)) {
                dependenciesMissing = true;
                getLogger().severe(dependency + " is not running (see its errors above), so " + getName() + " stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        nexus = Nexus.api();
        if (!nexus.versions().require(this, 10)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        AnalyticsStore store;
        try {
            store = new AnalyticsStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the analytics tables; disabling NexusAnalytics.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new AnalyticsService(this, store, AnalyticsSettings.from(config, getServer().getName() + ":" + getServer().getPort()), System::currentTimeMillis);
        store.closeDangling(service.settings().serverId());
        getServer().getPluginManager().registerEvents(new AnalyticsListener(service), this);
        getServer().getServicesManager().register(AnalyticsService.class, service, this, ServicePriority.Normal);
        for (var online : getServer().getOnlinePlayers()) {
            service.playerJoined(online);
        }
        AnalyticsCommands.registerAll(this);
        nexus.capabilities().provide("analytics.count", getName());
        nexus.modules().register(this, "analytics", this::reload);
        schedule();
    }

    private void schedule() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
        long sample = service.settings().sampleSeconds() * 20L;
        tasks.add(getServer().getScheduler().runTaskTimer(this, this::sample, sample, sample));
        tasks.add(getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            service.heartbeat();
            service.flushCounters();
        }, 600L, 600L));
        long day = 24L * 60 * 60 * 20;
        tasks.add(getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            long cutoff = System.currentTimeMillis() - service.settings().keepDays() * 86_400_000L;
            service.store().purge(cutoff, service.dayOf(cutoff));
        }, 1200L, day));
    }

    void sample() {
        double tps = 0;
        try {
            double[] t = getServer().getTPS();
            tps = t.length > 0 ? Math.min(20.0, t[0]) : 0;
        } catch (RuntimeException ignored) {
            // not available in every environment
        }
        int entities = 0;
        for (var w : getServer().getWorlds()) {
            try {
                entities += w.getEntityCount();
            } catch (RuntimeException ignored) {
                // skip
            }
        }
        Runtime rt = Runtime.getRuntime();
        service.takeSample(getServer().getOnlinePlayers().size(), tps, (int) ((rt.totalMemory() - rt.freeMemory()) / 1_048_576L), entities);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        tasks.forEach(BukkitTask::cancel);
        if (service != null) {
            try {
                service.closeAll();
                service.flushCounters();
            } catch (RuntimeException e) {
                getLogger().warning("Could not write the last sessions (the database is already closed): " + e.getMessage());
            }
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.capabilities().withdrawAll(getName());
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        service.update(AnalyticsSettings.from(config, getServer().getName() + ":" + getServer().getPort()));
        nexus.commands().unregisterAll(this);
        AnalyticsCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        schedule();
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public ConfigFile settingsFile() {
        return config;
    }

    public ConfigFile menus() {
        return menus;
    }

    public MessageBundle messages() {
        return messages;
    }

    public AnalyticsService service() {
        return service;
    }
}
