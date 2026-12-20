package dev.nexus.relationships;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.relationships.command.PartnerCommands;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusRelationships: partners with a shared home and small, capped perks. Needs NexusFriends: only friends can propose. */
public class NexusRelationships extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private RelService service;
    private BukkitTask perkTask;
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
        RelStore store;
        try {
            store = new RelStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the relationship tables; disabling NexusRelationships.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new RelService(this, nexus, store, config, messages, RelSettings.from(config), System::currentTimeMillis);
        getServer().getPluginManager().registerEvents(new RelListener(this, service, messages), this);
        getServer().getServicesManager().register(RelService.class, service, this, ServicePriority.Normal);
        for (var online : getServer().getOnlinePlayers()) {
            service.load(online.getUniqueId());
        }
        PartnerCommands.registerAll(this);
        nexus.placeholders().register("partner", (player, params) -> {
            if (player == null) {
                return null;
            }
            return switch (params) {
                case "name" -> service.linkOf(player.getUniqueId()).map(l -> l.otherName(player.getUniqueId())).orElse("");
                case "has" -> String.valueOf(service.linkOf(player.getUniqueId()).isPresent());
                default -> null;
            };
        });
        nexus.capabilities().provide("social.relationships", getName());
        nexus.modules().register(this, "relationships", this::reload);
        perkTask = getServer().getScheduler().runTaskTimer(this, service::perkTick, 1200L, 1200L);
        purgeTask = getServer().getScheduler().runTaskTimerAsynchronously(this, () ->
                store.purge(System.currentTimeMillis() - service.settings().proposalHours() * 3_600_000L), 1200L, 60L * 60 * 20);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (perkTask != null) {
            perkTask.cancel();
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
        service.update(RelSettings.from(config));
        nexus.commands().unregisterAll(this);
        PartnerCommands.registerAll(this);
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

    public RelService service() {
        return service;
    }
}
