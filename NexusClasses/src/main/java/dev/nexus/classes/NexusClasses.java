package dev.nexus.classes;

import dev.nexus.classes.command.ClassCommands;
import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.flag.FlagDefinition;
import dev.nexus.core.message.MessageBundle;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.logging.Level;

/** NexusClasses: combat roles with specialisations, class levels, loadouts of active abilities and balance tools. */
public class NexusClasses extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile defs;
    private ConfigFile menus;
    private MessageBundle messages;
    private ClassService service;
    private ClassListener listener;
    private BukkitTask saver;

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
        defs = nexus.configs().loadContent(this, "classes.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        ClassStore store;
        try {
            store = new ClassStore(nexus.database());
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not create the class tables; disabling NexusClasses.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        ClassCatalog catalog = ClassCatalog.load(defs, getLogger());
        service = new ClassService(this, nexus, store, catalog, ClassSettings.from(config), new Bridges(this));
        listener = new ClassListener(this, service);
        getServer().getPluginManager().registerEvents(listener, this);
        getServer().getServicesManager().register(ClassService.class, service, this, ServicePriority.Normal);
        nexus.flags().register(new FlagDefinition("class-abilities", getName(), "Class abilities can be cast here", true));
        ClassCommands.registerAll(this);
        registerPlaceholders();
        for (Player p : getServer().getOnlinePlayers()) {
            service.load(p);
        }
        long save = Math.max(60, config.getLong("save-interval-seconds", 120)) * 20L;
        saver = getServer().getScheduler().runTaskTimer(this, service::saveAll, save, save);
        nexus.capabilities().provide("rpg.classes", getName());
        nexus.modules().register(this, "classes", this::reload);
        getLogger().info("Loaded " + catalog.size() + " classes.");
    }

    private void registerPlaceholders() {
        nexus.placeholders().register("classes", (player, params) -> {
            Player online = player == null ? null : player.getPlayer();
            if (online == null) {
                return null;
            }
            ClassDef def = service.classOf(online.getUniqueId());
            return switch (params) {
                case "name" -> def == null ? "" : def.name();
                case "id" -> def == null ? "" : def.id();
                case "role" -> def == null ? "" : def.role().name().toLowerCase(java.util.Locale.ROOT);
                case "level" -> String.valueOf(service.levelOf(online.getUniqueId()));
                case "spec" -> service.specOf(online.getUniqueId());
                default -> null;
            };
        });
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (saver != null) {
            saver.cancel();
        }
        if (service != null) {
            service.saveAll();
            service.clearAll();
        }
        getServer().getServicesManager().unregisterAll(this);
        if (nexus != null) {
            nexus.flags().unregisterAll(getName());
            nexus.placeholders().unregister("classes");
            nexus.capabilities().withdrawAll(getName());
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
    }

    public void reload() {
        config.reload();
        defs.reload();
        menus.reload();
        messages.reload();
        service.update(ClassCatalog.load(defs, getLogger()), ClassSettings.from(config));
        nexus.commands().unregisterAll(this);
        ClassCommands.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        for (Player p : getServer().getOnlinePlayers()) {
            service.apply(p);
        }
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

    public ClassService service() {
        return service;
    }

    public ClassListener listener() {
        return listener;
    }
}
