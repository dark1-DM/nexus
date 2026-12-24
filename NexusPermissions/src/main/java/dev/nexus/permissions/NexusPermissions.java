package dev.nexus.permissions;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.permissions.command.PermsCommand;
import dev.nexus.permissions.integration.Placeholders;
import dev.nexus.permissions.integration.VaultHook;
import dev.nexus.permissions.storage.PermissionStore;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;

/**
 * NexusPermissions: groups, inheritance, prefixes, meta, temporary ranks and tracks, stored in the NexusCore database.
 * With MySQL, every server of a network shares the same data and picks up changes from the others within seconds.
 */
public class NexusPermissions extends JavaPlugin {

    private boolean dependenciesMissing;
    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private ConfigFile rolesFile;
    private dev.nexus.permissions.roles.RoleTemplates roleTemplates;
    private MessageBundle messages;
    private PermissionStore store;
    private PermissionsManager manager;
    private VaultHook vault;
    private final List<BukkitTask> timers = new ArrayList<>();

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
        if (!nexus.versions().require(this, 7)) {
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        rolesFile = nexus.configs().loadContent(this, "roles.yml");
        roleTemplates = dev.nexus.permissions.roles.RoleTemplates.parse(rolesFile.raw(), getLogger());
        messages = nexus.messages().load(this, "messages.yml");
        if (getServer().getPluginManager().getPlugin("LuckPerms") != null) {
            getLogger().warning("LuckPerms is installed too. Two permission plugins give unpredictable results: remove one "
                    + "of them (import LuckPerms data first with /perms import).");
        }
        try {
            store = new PermissionStore(nexus.database());
            manager = new PermissionsManager(this, store, settings());
            manager.loadAllBlocking();
        } catch (SQLException e) {
            getLogger().log(Level.SEVERE, "Could not set up the permission tables; NexusPermissions stays off.", e);
            dependenciesMissing = true;
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getServer().getPluginManager().registerEvents(manager, this);
        getServer().getServicesManager().register(PermissionsManager.class, manager, this, org.bukkit.plugin.ServicePriority.Normal);
        // Players already online (a late start): load them like a join.
        for (Player p : getServer().getOnlinePlayers()) {
            manager.load(p);
        }
        if (getServer().getPluginManager().getPlugin("Vault") != null) {
            vault = new VaultHook(this);
            vault.register();
        }
        Placeholders.register(this);
        nexus.permissions().setMetaSource((player, key) -> manager.result(player.getUniqueId())
                .map(r -> r.meta().get(key.toLowerCase(java.util.Locale.ROOT))).orElse(null));
        PermsCommand.registerAll(this);
        dev.nexus.permissions.command.RolesCommand.registerAll(this);
        nexus.adminSections().register(new dev.nexus.core.admin.AdminSection("roles", getName(), "Roles",
                "Create roles, set permissions and assign players", org.bukkit.Material.GOLDEN_HELMET, "nexusperms.command.roles",
                p -> p.performCommand("roles")));
        startTimers();
        nexus.modules().register(this, "permissions", this::reload);
        getLogger().info("Loaded " + manager.groups().size() + " groups and " + manager.tracks().size() + " tracks"
                + (syncEnabled() ? "; network sync on (server '" + manager.settings().server() + "')." : "."));
    }

    PermissionsManager.Settings settings() {
        String server = config.getString("server-name", "main");
        if (server.isBlank()) {
            server = "main";
        }
        String def = config.getString("default-group", "default").toLowerCase(java.util.Locale.ROOT);
        return new PermissionsManager.Settings(server, def, config.getBoolean("login.deny-on-error", true),
                config.getString("login.error-message", "Your permissions could not be loaded. Please try again in a moment."));
    }

    boolean syncEnabled() {
        String mode = config.getWord("network.sync", "auto");
        return mode.equals("on") || mode.equals("true") || (mode.equals("auto") && store.isMysql());
    }

    private void startTimers() {
        timers.forEach(BukkitTask::cancel);
        timers.clear();
        if (syncEnabled()) {
            long every = Math.max(5, config.getLong("network.interval-ticks", 20));
            timers.add(getServer().getScheduler().runTaskTimerAsynchronously(this, manager::pollChanges, every, every));
        }
        timers.add(getServer().getScheduler().runTaskTimer(this, manager::checkExpiry, 20L, 20L));
        timers.add(getServer().getScheduler().runTaskTimer(this, manager::purgeExpired, 1200L, 6000L));
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        timers.forEach(BukkitTask::cancel);
        timers.clear();
        if (vault != null) {
            vault.unregister();
        }
        if (nexus != null) {
            nexus.adminSections().unregisterAll(getName());
            nexus.permissions().setMetaSource(null);
            nexus.placeholders().unregister("perms");
            nexus.modules().unregister(this);
            nexus.commands().unregisterAll(this);
            dev.nexus.menus.NexusMenus.closeMenusOf(this);
        }
        if (manager != null) {
            manager.shutdown();
        }
        getServer().getServicesManager().unregisterAll(this);
    }

    public void reload() {
        config.reload();
        menus.reload();
        rolesFile.reload();
        roleTemplates = dev.nexus.permissions.roles.RoleTemplates.parse(rolesFile.raw(), getLogger());
        messages.reload();
        manager.update(settings());
        startTimers();
        nexus.commands().unregisterAll(this);
        PermsCommand.registerAll(this);
        dev.nexus.permissions.command.RolesCommand.registerAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
        manager.applyAll();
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

    /** The escalation check of the roles panel, read from {@code roles.escalation-guard} each time so a reload applies it. */
    public dev.nexus.permissions.roles.RoleGuard roleGuard() {
        return new dev.nexus.permissions.roles.RoleGuard(config.getBoolean("roles.escalation-guard", true));
    }

    public dev.nexus.permissions.roles.RoleTemplates roleTemplates() {
        return roleTemplates;
    }

    public PermissionsManager manager() {
        return manager;
    }

    public PermissionStore store() {
        return store;
    }
}
