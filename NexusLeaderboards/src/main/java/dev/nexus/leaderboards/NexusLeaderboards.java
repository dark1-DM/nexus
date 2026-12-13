package dev.nexus.leaderboards;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.leaderboards.command.LeaderboardCommands;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusLeaderboards: kills, deaths, killstreaks and other rankings with menus, placeholders and hologram boards. */
public class NexusLeaderboards extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private StatStore store;
    private StatTracker tracker;
    private LeaderboardService service;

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
        try {
            store = new StatStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the stats table; disabling NexusLeaderboards.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        tracker = new StatTracker(this, store);
        tracker.configure(config.getInt("anti-farm.same-victim-seconds", 120));
        service = new LeaderboardService(this, nexus, tracker, config);
        registerBuiltins();
        getServer().getPluginManager().registerEvents(tracker, this);
        getServer().getServicesManager().register(LeaderboardService.class, service, this, ServicePriority.Normal);
        nexus.placeholders().register("lb", (player, params) -> service.placeholder(player, params));
        nexus.placeholders().register("stats", (player, params) -> service.statPlaceholder(player, params));
        LeaderboardCommands.registerAll(this);
        nexus.modules().register(this, "leaderboards", this::reload);
        // players who are already online (a reload) need their counters
        getServer().getOnlinePlayers().forEach(p -> tracker.reload(p.getUniqueId(), p.getName()));
        service.start();
    }

    private void registerBuiltins() {
        service.registry().unregisterAll(this);
        BuiltinMetrics.create(this, nexus, store, config.getInt("kdr-min-games", 5)).forEach(service.registry()::register);
        Plugin guilds = getServer().getPluginManager().getPlugin("NexusGuilds");
        if (guilds instanceof dev.nexus.guilds.NexusGuilds g && guilds.isEnabled()) {
            service.registry().register(GuildMetric.create(this, g));
        }
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (service != null) {
            service.stop();
            service.registry().unregisterAll(this);
        }
        if (tracker != null) {
            tracker.clear();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.placeholders().unregister("lb");
            nexus.placeholders().unregister("stats");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        tracker.configure(config.getInt("anti-farm.same-victim-seconds", 120));
        service.config(config);
        registerBuiltins();
        nexus.commands().unregisterAll(this);
        LeaderboardCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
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

    public LeaderboardService boards() {
        return service;
    }

    public StatStore store() {
        return store;
    }
}
