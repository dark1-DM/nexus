package dev.nexus.talents;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.talents.command.TalentCommands;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusTalents: talent trees with points, prerequisites, respec and effects. Other plugins add trees, effect types and points through {@link TalentService}. */
public class NexusTalents extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile treesFile;
    private ConfigFile menus;
    private MessageBundle messages;
    private TalentService service;
    private BukkitTask restoreTask;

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
        treesFile = nexus.configs().loadContent(this, "trees.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        TalentStore store;
        try {
            store = new TalentStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the talent tables; disabling NexusTalents.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        service = new TalentService(this, nexus, store, messages, TalentSettings.from(config));
        service.loadFileTrees(treesFile);
        getServer().getPluginManager().registerEvents(new TalentListener(this, service), this);
        getServer().getServicesManager().register(TalentService.class, service, this, ServicePriority.Normal);
        TalentCommands.registerAll(this);
        for (Player online : getServer().getOnlinePlayers()) {
            service.load(online);
        }
        nexus.placeholders().register("talents", (player, params) -> {
            if (player == null) {
                return null;
            }
            if (params.startsWith("points_")) {
                return String.valueOf(service.points(player.getUniqueId(), params.substring("points_".length())));
            }
            return params.equals("points") ? String.valueOf(service.points(player.getUniqueId(), "talent")) : null;
        });
        nexus.capabilities().provide("rpg.talents", getName());
        nexus.modules().register(this, "talents", this::reload);
        restoreTask = getServer().getScheduler().runTaskTimer(this, () -> {
            for (Player p : getServer().getOnlinePlayers()) {
                if (service.loaded(p.getUniqueId())) {
                    service.restore(p);
                }
            }
        }, 600L, 600L);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (restoreTask != null) {
            restoreTask.cancel();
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
        treesFile.reload();
        menus.reload();
        messages.reload();
        service.update(TalentSettings.from(config));
        service.loadFileTrees(treesFile);
        for (Player p : getServer().getOnlinePlayers()) {
            if (service.loaded(p.getUniqueId())) {
                service.applyAll(p);
            }
        }
        nexus.commands().unregisterAll(this);
        TalentCommands.registerAll(this);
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

    public TalentService service() {
        return service;
    }
}
