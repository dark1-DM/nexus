package dev.nexus.events;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.events.command.EventCommands;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusEvents: scheduled competitions counted from the shared progress events, with leaderboards and once-only prizes. */
public class NexusEvents extends JavaPlugin implements Listener {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private EventService service;
    private BukkitTask ticker;
    private org.bukkit.scheduler.BukkitTask displayTicker;
    private EventDisplay display;
    private WorldEvents worldEvents;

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
        EventStore store;
        try {
            store = new EventStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the event tables; disabling NexusEvents.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new EventService(this, nexus, store, EventDef.load(config));
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getServicesManager().register(EventService.class, service, this, ServicePriority.Normal);
        EventCommands.registerAll(this);
        nexus.capabilities().provide("events.competitions", getName());
        nexus.modules().register(this, "events", this::reload);
        getServer().getScheduler().runTaskLaterAsynchronously(this, () -> service.restore(System.currentTimeMillis()), 40L);
        display = new EventDisplay(this);
        worldEvents = new WorldEvents(this);
        service.availability(worldEvents::available);
        getServer().getPluginManager().registerEvents(worldEvents, this);
        displayTicker = getServer().getScheduler().runTaskTimer(this, () -> {
            long now = System.currentTimeMillis();
            worldEvents.tick(now);
            display.tick(now);
        }, 20L, 20L);
        ticker = getServer().getScheduler().runTaskTimerAsynchronously(this, () -> {
            service.flush();
            service.tick(System.currentTimeMillis());
        }, 200L, 100L);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onProgress(NexusProgressEvent e) {
        service.onProgress(e);
    }

    @EventHandler
    public void onStarted(EventStartedEvent e) {
        broadcast("broadcast.started", dev.nexus.core.message.Placeholders.of("event", e.name()));
    }

    @EventHandler
    public void onEnded(EventEndedEvent e) {
        if (e.goalReached() != null) {
            broadcast(e.goalReached() ? "broadcast.goal-reached" : "broadcast.goal-missed", dev.nexus.core.message.Placeholders.of("event", e.name()));
            return;
        }
        String winner = e.ranking().isEmpty() ? "nobody" : e.ranking().get(0).name();
        broadcast("broadcast.ended", dev.nexus.core.message.Placeholders.of("event", e.name(), "winner", winner));
    }

    private void broadcast(String key, dev.nexus.core.message.Placeholders ph) {
        for (var p : getServer().getOnlinePlayers()) {
            messages.send(p, key, ph);
        }
        messages.send(getServer().getConsoleSender(), key, ph);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (ticker != null) {
            ticker.cancel();
        }
        if (displayTicker != null) {
            displayTicker.cancel();
        }
        if (display != null) {
            display.clear();
        }
        if (worldEvents != null) {
            worldEvents.removeAll();
        }
        if (service != null) {
            service.flush();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.capabilities().withdrawAll(getName());
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    @EventHandler
    public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) {
        if (display != null) {
            display.forget(e.getPlayer());
        }
    }

    /** Writes one setting of an event to config.yml and uses it from now on. */
    public void saveEventValue(String id, String path, Object value) {
        config.set("events." + id + "." + path, value);
        config.save();
        service.update(EventDef.load(config));
    }

    public WorldEvents worldEvents() {
        return worldEvents;
    }

    public EventDisplay display() {
        return display;
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        service.update(EventDef.load(config));
        nexus.commands().unregisterAll(this);
        EventCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    public NexusAPI nexus() {
        return nexus;
    }

    public EventService service() {
        return service;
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
}
