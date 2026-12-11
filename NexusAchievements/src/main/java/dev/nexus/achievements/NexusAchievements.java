package dev.nexus.achievements;

import dev.nexus.achievements.command.AchievementCommands;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusAchievements: achievements, titles and badges. Owns the chosen title; Profiles only shows it. */
public class NexusAchievements extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile definitions;
    private ConfigFile menus;
    private MessageBundle messages;
    private AchievementService service;
    private BukkitTask saveTask;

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
        definitions = nexus.configs().load(this, "achievements.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        AchievementStore store;
        try {
            store = new AchievementStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the achievement tables; disabling NexusAchievements.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new AchievementService(this, nexus, messages, store, AchievementCatalog.load(definitions, getLogger()), config.getBoolean("broadcast", true));
        getServer().getPluginManager().registerEvents(new AchievementListener(service), this);
        getServer().getServicesManager().register(AchievementService.class, service, this, ServicePriority.Normal);
        for (var p : getServer().getOnlinePlayers()) {
            service.load(p.getUniqueId());
        }
        AchievementCommands.registerAll(this);
        nexus.capabilities().provide("social.achievements", getName());
        nexus.modules().register(this, "achievements", this::reload);
        saveTask = getServer().getScheduler().runTaskTimerAsynchronously(this, service::saveDirty, 600L, 600L);
        getLogger().info(service.catalog().size() + " achievements loaded.");
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (saveTask != null) {
            saveTask.cancel();
        }
        try {
            service.flushAll().get(5, java.util.concurrent.TimeUnit.SECONDS);
        } catch (Exception e) {
            getLogger().log(Level.WARNING, "Could not save all achievement progress on shutdown", e);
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
        definitions.reload();
        menus.reload();
        messages.reload();
        service.update(AchievementCatalog.load(definitions, getLogger()), config.getBoolean("broadcast", true));
        nexus.commands().unregisterAll(this);
        AchievementCommands.registerAll(this);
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

    public AchievementService service() {
        return service;
    }
}
