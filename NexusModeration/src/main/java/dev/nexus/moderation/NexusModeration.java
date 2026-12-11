package dev.nexus.moderation;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.moderation.command.ModerationCommands;
import dev.nexus.network.NetworkService;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusModeration: bans, mutes, warnings with escalation, kicks, reports and a punishment history. */
public class NexusModeration extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private ModerationService service;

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
        ModerationStore store;
        try {
            store = new ModerationStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the moderation tables; disabling NexusModeration.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new ModerationService(this, store, messages, ModerationSettings.from(config));
        getServer().getPluginManager().registerEvents(new ModerationListener(this, service, messages), this);
        getServer().getServicesManager().register(ModerationService.class, service, this, ServicePriority.Normal);
        if (getServer().getPluginManager().isPluginEnabled("NexusNetwork")) {
            RegisteredServiceProvider<NetworkService> reg = getServer().getServicesManager().getRegistration(NetworkService.class);
            if (reg != null) {
                service.attach(reg.getProvider());
                getLogger().info("Bans and mutes reach the other servers through NexusNetwork.");
            }
        }
        ModerationCommands.registerAll(this);
        nexus.capabilities().provide("moderation.punish", getName());
        nexus.modules().register(this, "moderation", this::reload);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (service != null) {
            service.detach();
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
        service.update(ModerationSettings.from(config));
        nexus.commands().unregisterAll(this);
        ModerationCommands.registerAll(this);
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

    public ModerationService service() {
        return service;
    }
}
