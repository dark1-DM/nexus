package dev.nexus.worlds;

import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.worlds.command.WorldsCommands;
import dev.nexus.worlds.menu.WorldsMenu;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.logging.Level;

/** NexusWorlds: persistent worlds. Requires NexusCore and NexusMenus. */
public class NexusWorlds extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private WorldManager manager;
    private PendingConfirms confirms;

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
        WorldStore store;
        try {
            store = new WorldStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the worlds table; disabling NexusWorlds.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        Path container;
        try {
            container = getServer().getWorldContainer().toPath();
        } catch (RuntimeException e) { // the test server has no world folder
            container = getDataFolder().toPath().resolve("worlds");
        }
        Path backups = getDataFolder().toPath().resolve("backups");
        try {
            Files.createDirectories(backups);
        } catch (java.io.IOException e) {
            getLogger().warning("Could not create the backups folder: " + e.getMessage());
        }
        confirms = new PendingConfirms(System::currentTimeMillis);
        try {
            manager = new WorldManager(getLogger(), store, new BukkitWorldAccess(container), nexus.teleports(),
                    WorldSettings.from(config, "server-" + getServer().getPort()), backups,
                    task -> getServer().getScheduler().runTask(this, task), task -> getServer().getScheduler().runTaskAsynchronously(this, task),
                    System::currentTimeMillis);
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not read the worlds table; disabling NexusWorlds.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getServicesManager().register(WorldManager.class, manager, this, ServicePriority.Normal);
        WorldsCommands.registerAll(this);
        nexus.capabilities().provide("worlds", getName());
        nexus.adminSections().register(new AdminSection("worlds", getName(), "Worlds", "Create, tune and back up worlds",
                Material.GRASS_BLOCK, "nexusworlds.use", p -> new WorldsMenu(this).open(p)));
        nexus.modules().register(this, "worlds", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("worlds_managed", String.valueOf(manager.managedWorlds().size()));
            out.put("worlds_loaded", String.valueOf(manager.views().stream().filter(WorldManager.View::loaded).count()));
        });
        // load after the server finished starting, so a long list does not hold up start-up
        getServer().getScheduler().runTask(this, () -> manager.loadAutoloadWorlds((task, delay) -> getServer().getScheduler().runTaskLater(this, task, delay)));
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.capabilities().withdrawAll(getName());
            nexus.adminSections().unregisterAll(getName());
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        menus.reload();
        messages.reload();
        manager.settings(WorldSettings.from(config, "server-" + getServer().getPort()));
        nexus.commands().unregisterAll(this);
        WorldsCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    /** Tells the sender how an operation went: {@code info.<key>} on success, {@code error.<key>} on failure. */
    public void report(CommandSender to, Result r) {
        messages.send(to, (r.ok() ? "info." : "error.") + r.key(), Placeholders.of("world", r.detail(), "detail", r.detail(), "file", r.detail()));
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

    public WorldManager manager() {
        return manager;
    }

    /** Replaces the manager and registers the commands again. Used by tests that run on a fake world folder. */
    public void useManager(WorldManager replacement) {
        this.manager = replacement;
        nexus.commands().unregisterAll(this);
        WorldsCommands.registerAll(this);
    }

    public PendingConfirms confirms() {
        return confirms;
    }
}
