package dev.nexus.holograms;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.holograms.command.HologramCommands;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusHolograms: floating text and item holograms made of display entities, saved in the Nexus database. */
public class NexusHolograms extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private HologramService service;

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
            service = new HologramService(this, nexus, new HologramStore(nexus.database()));
            applySettings();
            service.loadFromStore();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not read the holograms; disabling NexusHolograms.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(service, this);
        getServer().getServicesManager().register(HologramService.class, service, this, ServicePriority.Normal);
        HologramCommands.registerAll(this);
        nexus.placeholders().register("holograms", (player, params) -> switch (params) {
            case "count" -> String.valueOf(service.all().size());
            case "entities" -> String.valueOf(service.spawnedEntities());
            default -> null;
        });
        nexus.modules().register(this, "holograms", this::reload);
        // Worlds are loaded by now, so the holograms in loaded chunks can be drawn.
        getServer().getScheduler().runTask(this, service::start);
    }

    private void applySettings() {
        service.configure(config.getInt("update.resolution-ticks", 10), config.getInt("update.default-interval-ticks", 20));
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (service != null) {
            service.stop();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.placeholders().unregister("holograms");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        applySettings();
        try {
            service.stop();
            service.loadFromStore();
            service.start();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not reload the holograms.", e);
        }
        nexus.commands().unregisterAll(this);
        HologramCommands.registerAll(this);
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

    public HologramService holograms() {
        return service;
    }
}
