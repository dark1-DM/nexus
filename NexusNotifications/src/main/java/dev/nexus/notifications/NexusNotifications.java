package dev.nexus.notifications;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.notifications.command.NotificationCommands;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusNotifications: one notification bus (chat, action bar, title, boss bar, sound), inbox, preferences, offline queue. */
public class NexusNotifications extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private NotificationService service;
    private BukkitTask purgeTask;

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
        NotificationStore store;
        try {
            store = new NotificationStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the notification tables; disabling NexusNotifications.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new NotificationService(this, store, NotificationSettings.from(config));
        getServer().getPluginManager().registerEvents(service, this);
        getServer().getServicesManager().register(NotificationService.class, service, this, ServicePriority.Normal);
        for (var online : getServer().getOnlinePlayers()) {
            store.loadPrefs(online.getUniqueId()).thenAccept(m -> service.deliverPending(online.getUniqueId()));
        }
        NotificationCommands.registerAll(this);
        nexus.capabilities().provide("notifications.send", getName());
        nexus.modules().register(this, "notifications", this::reload);
        long day = 24L * 60 * 60 * 20;
        purgeTask = getServer().getScheduler().runTaskTimerAsynchronously(this, () ->
                service.store().purgeOlderThan(System.currentTimeMillis() - config.getInt("inbox-days", 30) * 86_400_000L), 600L, day);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (purgeTask != null) {
            purgeTask.cancel();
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
        service.update(NotificationSettings.from(config));
        nexus.commands().unregisterAll(this);
        NotificationCommands.registerAll(this);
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

    /** The service other plugins use (also registered with Bukkit's ServicesManager). */
    public NotificationService service() {
        return service;
    }
}
