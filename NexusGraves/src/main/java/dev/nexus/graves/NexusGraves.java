package dev.nexus.graves;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.graves.command.GraveCommands;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusGraves: deaths leave a grave that keeps the drops for the owner, then for everybody, then lets them go. */
public class NexusGraves extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private GraveService service;
    private BukkitTask ticker;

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
            service = new GraveService(this, new GraveStore(nexus.database()), messages, GraveSettings.from(config), System::currentTimeMillis);
            int loaded = service.load();
            if (loaded > 0) {
                getLogger().info("Loaded " + loaded + " graves.");
            }
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not read the graves; disabling NexusGraves.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(new GraveListener(this, service, messages), this);
        getServer().getServicesManager().register(GraveService.class, service, this, ServicePriority.Normal);
        GraveCommands.registerAll(this);
        nexus.placeholders().register("graves", (player, params) -> {
            if (player == null) {
                return null;
            }
            return switch (params) {
                case "count" -> String.valueOf(service.count(player.getUniqueId()));
                default -> null;
            };
        });
        nexus.capabilities().provide("world.graves", getName());
        nexus.modules().register(this, "graves", this::reload);
        ticker = getServer().getScheduler().runTaskTimer(this, service::tick, 20L, 20L);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (ticker != null) {
            ticker.cancel();
        }
        if (service != null) {
            service.shutdown();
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
        service.update(GraveSettings.from(config));
        nexus.commands().unregisterAll(this);
        GraveCommands.registerAll(this);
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

    public GraveService service() {
        return service;
    }
}
