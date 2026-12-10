package dev.nexus.pluginmanager;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.pluginmanager.command.PmCommands;
import dev.nexus.pluginmanager.config.BackupManager;
import dev.nexus.pluginmanager.errors.ErrorMonitor;
import dev.nexus.pluginmanager.integration.IntegrationAdapter;
import dev.nexus.pluginmanager.integration.IntegrationManager;
import dev.nexus.pluginmanager.integration.KnownPlugins;
import dev.nexus.pluginmanager.integration.VerifiedRegistry;
import dev.nexus.pluginmanager.integration.adapter.LuckPermsAdapter;
import dev.nexus.pluginmanager.integration.adapter.PlaceholderApiAdapter;
import dev.nexus.pluginmanager.integration.adapter.VaultAdapter;
import dev.nexus.pluginmanager.scan.PluginScanner;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.List;

/**
 * NexusPluginManager: a read-only overview of every plugin on the server, with dependency checks and details.
 * It never reloads, edits or disables another plugin. Nothing runs in the background; data is gathered when a
 * command asks for it.
 */
public class NexusPluginManager extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private dev.nexus.pluginmanager.gui.PmGui gui;
    private MessageBundle messages;
    private PluginScanner scanner;
    private IntegrationManager integrations;
    private ErrorMonitor errors;
    private BackupManager backups;
    private dev.nexus.pluginmanager.updates.UpdateService updates;

    @Override
    public void onEnable() {
        // Checked before any NexusCore class is touched: if NexusCore (or NexusMenus) failed to start, their classes
        // are gone and using them would only end in NoClassDefFoundError.
        for (String dependency : getPluginMeta().getPluginDependencies()) {
            if (!getServer().getPluginManager().isPluginEnabled(dependency)) {
                dependenciesMissing = true;
                getLogger().severe(dependency + " is not running (see its errors above), so " + getName() + " stays off.");
                getServer().getPluginManager().disablePlugin(this);
                return;
            }
        }
        nexus = Nexus.api();
        if (!nexus.versions().require(this, 4)) {
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        config = nexus.configs().load(this, "config.yml");
        messages = nexus.messages().load(this, "messages.yml");
        menus = nexus.configs().load(this, "menus.yml");
        gui = new dev.nexus.pluginmanager.gui.PmGui(this);
        File dataFolder = getDataFolder();
        scanner = new PluginScanner(getServer(), dataFolder.getParentFile());
        integrations = new IntegrationManager(getServer(), nexus, KnownPlugins.load(getResource("known-plugins.yml")),
                List.<IntegrationAdapter>of(new VaultAdapter(), new LuckPermsAdapter(), new PlaceholderApiAdapter()),
                VerifiedRegistry.load(getResource("verified-integrations.yml")));
        errors = new ErrorMonitor(this);
        if (!errors.start()) {
            errors = null;
        }
        backups = new BackupManager(dataFolder.toPath().resolve("backups"), config.getInt("backups.max-files", 300),
                config.getInt("backups.max-file-kb", 2048) * 1024L, config.getInt("backups.max-total-mb", 25) * 1024L * 1024L,
                System::currentTimeMillis);
        updates = new dev.nexus.pluginmanager.updates.UpdateService(config, new dev.nexus.pluginmanager.updates.UpdateChecker(
                new dev.nexus.pluginmanager.updates.JdkHttpGetter(java.util.Set.of("api.modrinth.com", "api.github.com"),
                        "NexusPluginManager/" + getPluginMeta().getVersion(), false),
                dev.nexus.pluginmanager.updates.UpdateChecker.Endpoints.PUBLIC, false), System::currentTimeMillis);
        registerCommands();
        nexus.modules().register(this, "pluginmanager", this::reload);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing || nexus == null) {
            return;
        }
        if (errors != null) {
            errors.stop();
        }
        nexus.modules().unregister(this);
        nexus.commands().unregisterAll(this);
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    /** Re-reads config.yml and messages.yml. Command names and aliases change only after a restart. */
    public void reload() {
        config.reload();
        messages.reload();
        menus.reload();
        dev.nexus.menus.NexusMenus.closeMenusOf(this);
    }

    private void registerCommands() {
        NexusCommand cmd = nexus.commands().create(this, config, "pm", "pm", List.of("pluginmanager", "npm"),
                "pluginmanager.use", messages);
        if (cmd == null) {
            return;
        }
        PmCommands.register(this, cmd);
        dev.nexus.pluginmanager.command.UpdateCommands.register(this, cmd);
        nexus.commands().register(cmd);
    }

    public NexusAPI nexus() {
        return nexus;
    }

    /** The menu layouts (menus.yml). */
    public ConfigFile menus() {
        return menus;
    }

    public dev.nexus.pluginmanager.gui.PmGui gui() {
        return gui;
    }

    public ConfigFile settings() {
        return config;
    }

    public MessageBundle messages() {
        return messages;
    }

    /** The error monitor, or null when it is switched off in config.yml. */
    public ErrorMonitor errors() {
        return errors;
    }

    public dev.nexus.pluginmanager.updates.UpdateService updates() {
        return updates;
    }

    public BackupManager backups() {
        return backups;
    }

    public PluginScanner scanner() {
        return scanner;
    }

    public IntegrationManager integrations() {
        return integrations;
    }

    /** Takes a fresh snapshot of the server's plugins. Main thread only. */
    public ServerSnapshot snapshot() {
        return scanner.scan();
    }
}
