package dev.nexus.portals;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.portals.command.PortalCommands;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusPortals: box-shaped portals that teleport between worlds and spawns and run commands. */
public class NexusPortals extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private PortalService portals;
    private PortalListener listener;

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
            portals = new PortalService(this, nexus, new PortalStore(nexus.database()));
            applySettings();
            portals.loadFromStore();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not read the portals; disabling NexusPortals.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        listener = new PortalListener(this);
        getServer().getPluginManager().registerEvents(listener, this);
        getServer().getServicesManager().register(PortalService.class, portals, this, ServicePriority.Normal);
        PortalCommands.registerAll(this);
        nexus.placeholders().register("portals", (player, params) -> params.equals("count") ? String.valueOf(portals.all().size()) : null);
        nexus.modules().register(this, "portals", this::reload);
        portals.start();
    }

    private void applySettings() {
        portals.configure(config.getInt("particles.interval-ticks", 10), config.getDouble("particles.spacing", 0.6),
                config.getInt("particles.max-points", 160), config.getDouble("particles.view-range", 40));
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (portals != null) {
            portals.stop();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.placeholders().unregister("portals");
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
            portals.loadFromStore();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not reload the portals.", e);
        }
        nexus.commands().unregisterAll(this);
        PortalCommands.registerAll(this);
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

    public PortalService portals() {
        return portals;
    }

    public PortalListener listener() {
        return listener;
    }

    /** True when NexusSpawn is running, so spawn destinations resolve. */
    public boolean spawnAvailable() {
        return SpawnAccess.available(this);
    }

    /** True when NexusWorld is running, so a region can be turned into a portal. */
    public boolean worldAvailable() {
        return SpawnAccess.worldAvailable(this);
    }

    /** The bounds of a NexusWorld region, or null. */
    public int[] regionBox(String world, String region) {
        return worldAvailable() ? SpawnAccess.regionBox(this, world, region) : null;
    }

    public java.util.List<String> spawnNames() {
        return spawnAvailable() ? SpawnAccess.spawnNames(this) : java.util.List.of();
    }
}
