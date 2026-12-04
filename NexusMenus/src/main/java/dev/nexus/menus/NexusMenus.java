package dev.nexus.menus;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.menus.bedrock.BedrockForms;
import dev.nexus.menus.panel.AdminMenu;
import dev.nexus.menus.panel.ModulesMenu;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

/**
 * NexusMenus: the shared GUI framework of the Nexus ecosystem. Owns the menu click listener, the theme
 * (presets in menus.yml), shared menus (confirm, icon picker, admin panel) and the optional Bedrock form view.
 * Every Nexus plugin with menus declares {@code depend: [NexusCore, NexusMenus]}.
 */
public class NexusMenus extends JavaPlugin {

    /** True when a required plugin was not running at start-up; nothing was set up, so nothing is shut down. */
    private boolean dependenciesMissing;

    private static volatile NexusMenus instance;

    private NexusAPI nexus;
    private ConfigFile config;
    private ConfigFile menus;
    private MessageBundle messages;
    private MenuListener listener;
    private BedrockForms forms;

    /** The click listener and menu registry. Available once NexusMenus is enabled. */
    public static MenuListener service() {
        NexusMenus plugin = instance;
        if (plugin == null) {
            throw new IllegalStateException("NexusMenus is not enabled");
        }
        return plugin.listener;
    }

    /**
     * Closes every open menu owned by {@code owner} (all menus when null). Safe to call from a plugin's onDisable even
     * when NexusMenus is already disabled.
     */
    public static void closeMenusOf(org.bukkit.plugin.Plugin owner) {
        NexusMenus plugin = instance;
        if (plugin != null && plugin.listener != null) {
            plugin.listener.closeMenus(owner);
        }
    }

    /**
     * First start after the split from NexusCore: a customised {@code plugins/NexusCore/gui.yml} becomes this plugin's
     * menus.yml (keys are the same), so nobody loses their theme. The old file is left in place.
     */
    private void importLegacyGuiFile() {
        java.io.File target = new java.io.File(getDataFolder(), "menus.yml");
        org.bukkit.plugin.Plugin core = getServer().getPluginManager().getPlugin("NexusCore");
        if (core == null) {
            return;
        }
        java.io.File legacy = new java.io.File(core.getDataFolder(), "gui.yml");
        if (target.exists() || !legacy.isFile()) {
            return;
        }
        try {
            java.nio.file.Files.createDirectories(getDataFolder().toPath());
            java.nio.file.Files.copy(legacy.toPath(), target.toPath());
            getLogger().info("Imported plugins/NexusCore/gui.yml as menus.yml (the old file is no longer used).");
        } catch (java.io.IOException e) {
            getLogger().warning("Could not import plugins/NexusCore/gui.yml: " + e.getMessage() + ". Using default menus.yml.");
        }
    }

    /** The running NexusMenus plugin, or null when it is not enabled. */
    public static NexusMenus get() {
        return instance;
    }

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
        importLegacyGuiFile();
        config = nexus.configs().load(this, "config.yml");
        menus = nexus.configs().load(this, "menus.yml");
        messages = nexus.messages().load(this, "messages.yml");
        listener = new MenuListener(this);
        forms = new BedrockForms(this, nexus);
        applySettings();
        getServer().getPluginManager().registerEvents(listener, this);
        instance = this;

        NexusCommand core = nexus.coreCommand();
        if (core != null) {
            core.addSub(SubCommand.of("menu").aliases("gui", "panel").permission(nexus.permissions().resolve("nexus.command.menu"))
                    .playerOnly().executes(ctx -> {
                        if (ctx.size() >= 1 && ctx.arg(0).equalsIgnoreCase("modules")) {
                            new ModulesMenu(this).open(ctx.player());
                        } else {
                            new AdminMenu(this).open(ctx.player());
                        }
                    }).completes((sender, args) -> args.length == 1 ? List.of("modules") : List.of()));
        }
        nexus.modules().register(this, "menus", this::reload);
    }

    @Override
    public void onDisable() {
        if (dependenciesMissing) {
            return;
        }
        if (listener != null) {
            listener.closeMenus(null);
        }
        if (nexus != null) {
            NexusCommand core = nexus.coreCommand();
            if (core != null) {
                core.removeSub("menu");
            }
            nexus.modules().unregister(this);
        }
        instance = null;
    }

    private void reload() {
        nexus.configs().reloadAll(this);
        messages.reload();
        applySettings();
        listener.refreshMenus(m -> true);
    }

    private void applySettings() {
        listener.configure(config.getLong("click-cooldown-ms", 150), null);
        GuiContext.configure(menus.getSection("presets"), menus.getSection("menus"), nexus.sounds(), messages,
                menus.getString("sounds.open", "menu-open"),
                menus.getString("sounds.click", "click"),
                menus.getString("sounds.error", "error"));
        GuiContext.layoutPresets(menus.getSection("layout-presets"));
        forms.configure(config.getSection("bedrock"));
    }

    public NexusAPI nexus() {
        return nexus;
    }

    /** menus.yml: theme presets, status texts and shared menu layouts. */
    public ConfigFile menusConfig() {
        return menus;
    }

    public ConfigFile settings() {
        return config;
    }

    public MessageBundle messages() {
        return messages;
    }

    /** Bedrock form view (Floodgate). */
    public BedrockForms forms() {
        return forms;
    }
}
