package dev.nexus.instances;

import dev.nexus.core.admin.AdminSection;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.instances.command.InstanceCommands;
import dev.nexus.instances.menu.InstancesMenu;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.logging.Level;

/** NexusInstances: temporary worlds from templates for dungeons, trials and minigames. Requires NexusCore and NexusMenus. */
public class NexusInstances extends JavaPlugin implements Listener {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private ConfigFile templatesFile;
    private MessageBundle messages;
    private InstanceManager manager;
    private volatile Map<String, InstanceTemplate> templates = Map.of();
    private BukkitTask loadTask;
    private BukkitTask maintainTask;
    private BukkitTask diskTask;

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
        templatesFile = nexus.configs().load(this, "templates.yml");
        messages = nexus.messages().load(this, "messages.yml");
        loadTemplates();
        InstanceStore store;
        try {
            store = new InstanceStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the instance tables; disabling NexusInstances.", e);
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
        try {
            Files.createDirectories(container);
        } catch (java.io.IOException e) {
            getLogger().warning("Could not create the world folder: " + e.getMessage());
        }
        Path templatesDir = getDataFolder().toPath().resolve("templates");
        try {
            Files.createDirectories(templatesDir);
        } catch (java.io.IOException e) {
            getLogger().warning("Could not create the templates folder: " + e.getMessage());
        }
        manager = new InstanceManager(this, store, InstanceSettings.from(config, "server-" + getServer().getPort()), new BukkitWorlds(), container,
                templatesDir, () -> templates, System::currentTimeMillis);
        int orphans = manager.recoverOrphans();
        if (orphans > 0) {
            getLogger().warning("Removed " + orphans + " instance world(s) left over from a crash or unclean stop.");
        }
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getServicesManager().register(InstanceManager.class, manager, this, ServicePriority.Normal);
        InstanceCommands.registerAll(this);
        nexus.capabilities().provide("instances", getName());
        nexus.adminSections().register(new AdminSection("instances", getName(), "Instances", "Running instance worlds",
                Material.ENDER_EYE, "nexusinstances.use", p -> new InstancesMenu(this).open(p)));
        nexus.modules().register(this, "instances", this::reload);
        nexus.modules().statistics(this, out -> {
            out.put("instances_active", String.valueOf(manager.active().size()));
            out.put("instances_queued", String.valueOf(manager.queued()));
            out.put("instances_created", String.valueOf(manager.createdTotal()));
            out.put("instances_loaded_worlds", String.valueOf(manager.loadedWorlds()));
        });
        for (var p : getServer().getOnlinePlayers()) {
            manager.recoverPlayer(p);
        }
        startTasks();
    }

    private void startTasks() {
        stopTasks();
        int interval = manager.settings().createIntervalTicks();
        loadTask = getServer().getScheduler().runTaskTimer(this, manager::processReady, interval, interval);
        maintainTask = getServer().getScheduler().runTaskTimer(this, manager::maintain, 20L, 20L);
        diskTask = getServer().getScheduler().runTaskTimerAsynchronously(this, manager::measureDisk, 1200L, 1200L);
    }

    private void stopTasks() {
        for (BukkitTask t : new BukkitTask[]{loadTask, maintainTask, diskTask}) {
            if (t != null) {
                t.cancel();
            }
        }
        loadTask = maintainTask = diskTask = null;
    }

    private void loadTemplates() {
        Map<String, InstanceTemplate> out = new LinkedHashMap<>();
        InstanceSettings s = InstanceSettings.from(config, "x");
        ConfigurationSection root = templatesFile.getSection("templates");
        if (root != null) {
            for (String key : root.getKeys(false)) {
                ConfigurationSection sec = root.getConfigurationSection(key);
                if (sec == null) {
                    continue;
                }
                if (!key.matches("[A-Za-z0-9_-]{1,32}")) {
                    getLogger().warning("Template name '" + key + "' is ignored: use letters, digits, - and _ only.");
                    continue;
                }
                InstanceTemplate t = InstanceTemplate.from(key, sec, s);
                if (!t.source().isBlank() && (t.source().contains("..") || t.source().contains("/") || t.source().contains("\\"))) {
                    getLogger().warning("Template '" + key + "': source must be a plain folder name. Ignored.");
                    continue;
                }
                out.put(t.name(), t);
            }
        }
        templates = out;
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        stopTasks();
        if (manager != null) {
            manager.shutdown();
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
        templatesFile.reload();
        messages.reload();
        loadTemplates();
        manager.settings(InstanceSettings.from(config, "server-" + getServer().getPort()));
        nexus.commands().unregisterAll(this);
        InstanceCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        startTasks();
    }

    // ------------------------------------------------------------------ events

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        var p = event.getPlayer();
        getServer().getScheduler().runTask(this, () -> {
            if (p.isOnline()) {
                manager.recoverPlayer(p);
            }
        });
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        var p = event.getPlayer();
        if (manager.isInstanceWorld(event.getFrom()) && !manager.isInstanceWorld(p.getWorld())) {
            manager.forget(p.getUniqueId()); // left by command or portal: nothing to return to any more
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        var p = event.getPlayer();
        manager.instanceOfWorld(p.getWorld()).filter(Instance::active).ifPresent(i -> {
            if (!event.isBedSpawn() && !event.isAnchorSpawn()) {
                event.setRespawnLocation(manager.spawnOf(i));
            }
        });
    }

    // ------------------------------------------------------------------ accessors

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

    public InstanceManager manager() {
        return manager;
    }

    public Map<String, InstanceTemplate> templates() {
        return templates;
    }
}
