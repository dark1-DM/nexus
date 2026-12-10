package dev.nexus.seasons;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.seasons.command.SeasonCommands;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusSeasons: a calendar with seasons and modifiers that other Nexus plugins read. */
public class NexusSeasons extends JavaPlugin implements Listener {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private SeasonService service;
    private BukkitTask task;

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
            service = new SeasonService(this, new SeasonRepository(nexus.database()), SeasonSettings.from(config));
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the season table; disabling NexusSeasons.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(service, this);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getServicesManager().register(SeasonService.class, service, this, ServicePriority.Normal);
        SeasonCommands.registerAll(this);
        nexus.placeholders().register("seasons", (player, params) -> {
            String world = player instanceof org.bukkit.entity.Player online ? online.getWorld().getName() : getServer().getWorlds().getFirst().getName();
            var season = service.current(world);
            if (season.isEmpty()) {
                return "";
            }
            return switch (params) {
                case "current" -> season.get().id();
                case "display" -> season.get().display();
                case "day" -> String.valueOf(service.dayOfSeason(world));
                case "days_left" -> String.valueOf(service.daysLeft(world));
                default -> null;
            };
        });
        nexus.capabilities().provide("seasons.calendar", getName());
        nexus.modules().register(this, "seasons", this::reload);
        schedule();
    }

    private void schedule() {
        if (task != null) {
            task.cancel();
        }
        long period = service.settings().checkSeconds() * 20L;
        task = getServer().getScheduler().runTaskTimer(this, () -> {
            service.check();
            service.weatherTick();
        }, 20L, period);
        getServer().getScheduler().runTaskTimerAsynchronously(this, service::refreshFromDatabase, period, period * 4);
    }

    @EventHandler
    public void onChange(SeasonChangeEvent event) {
        if (event.from() == null || !service.settings().announce()) {
            return;
        }
        World w = getServer().getWorld(event.world());
        if (w == null) {
            return;
        }
        for (var p : w.getPlayers()) {
            messages.send(p, "season.changed", Placeholders.create().parsed("season", event.to().display())
                    .add("description", event.to().description()));
        }
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (task != null) {
            task.cancel();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.placeholders().unregister("seasons");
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
        service.update(SeasonSettings.from(config));
        nexus.commands().unregisterAll(this);
        SeasonCommands.registerAll(this);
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

    public SeasonService service() {
        return service;
    }
}
