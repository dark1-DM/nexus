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
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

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
    private dev.nexus.menus.studio.MenuCustomizationStore studioStore;
    private final dev.nexus.menus.studio.MenuRegistry studioRegistry = new dev.nexus.menus.studio.MenuRegistry();
    private final dev.nexus.menus.config.ConfigEditor configEditor = new dev.nexus.menus.config.ConfigEditor(this);
    private final dev.nexus.menus.config.PresetService presets = new dev.nexus.menus.config.PresetService(this);
    private final Map<UUID, Map<String, dev.nexus.menus.studio.StudioSession>> studioSessions = new ConcurrentHashMap<>();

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
        studioStore = new dev.nexus.menus.studio.MenuCustomizationStore(getDataFolder().toPath(), getLogger());
        studioStore.load();
        listener = new MenuListener(this);
        forms = new BedrockForms(this, nexus);
        applySettings();
        getServer().getPluginManager().registerEvents(listener, this);
        getServer().getPluginManager().registerEvents(new dev.nexus.menus.studio.StudioListener(this), this);
        instance = this;

        NexusCommand core = nexus.coreCommand();
        if (core != null) {
            core.addSub(SubCommand.of("menu").aliases("panel").permission(nexus.permissions().resolve("nexus.command.menu"))
                    .playerOnly().executes(ctx -> {
                        if (ctx.size() >= 1 && ctx.arg(0).equalsIgnoreCase("modules")) {
                            new ModulesMenu(this).open(ctx.player());
                        } else if (dashboardInstead(ctx.player())) {
                            ctx.player().performCommand("nexus admin");
                        } else {
                            new AdminMenu(this).open(ctx.player());
                        }
                    }).completes((sender, args) -> args.length == 1 ? List.of("modules") : List.of()));
        }
        if (core != null) {
            core.addSub(SubCommand.of("gui").permission("nexus.menus.studio").playerOnly()
                    .executes(this::studioCommand).completes(this::studioComplete));
        }
        if (core != null) {
            core.addSub(SubCommand.of("config").permission(dev.nexus.menus.config.ConfigEditor.PERMISSION).playerOnly()
                    .executes(this::configCommand)
                    .completes((sender, args) -> args.length == 1 ? configEditor.plugins() : List.of()));
        }
        if (core != null) {
            core.addSub(SubCommand.of("control").permission(dev.nexus.menus.config.ConfigEditor.PERMISSION).playerOnly()
                    .executes(ctx -> controlCommand(ctx.player())));
        }
        nexus.modules().register(this, "menus", this::reload);
    }

    /**
     * NexusAdmin's dashboard covers everything the small panel here shows (status, modules, reload, debug), so
     * {@code /nexus menu} opens it when it is installed and the player may use it.
     */
    private boolean dashboardInstead(org.bukkit.entity.Player player) {
        return getServer().getPluginManager().isPluginEnabled("NexusAdmin") && player.hasPermission("nexusadmin.use");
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
                core.removeSub("gui");
            }
            nexus.modules().unregister(this);
        }
        instance = null;
    }

    private void reload() {
        nexus.configs().reloadAll(this);
        studioStore.load();
        messages.reload();
        applySettings();
        listener.refreshMenus(m -> true);
    }

    private void applySettings() {
        listener.configure(config.getLong("click-cooldown-ms", 150), null);
        org.bukkit.configuration.ConfigurationSection presets = dev.nexus.menus.style.MenuTheme.resolve(
                menus.getSection("presets"), menus.getSection("themes"), config.getString("theme", "nexus"),
                menus.getSection("seasons"), config.getString("season", "none"), getLogger()::warning);
        GuiContext.configure(presets, menus.getSection("menus"), nexus.sounds(), messages,
                menus.getString("sounds.open", "menu-open"),
                menus.getString("sounds.click", "click"),
                menus.getString("sounds.error", "error"));
        GuiContext.layoutPresets(menus.getSection("layout-presets"));
        forms.configure(config.getSection("bedrock"));
    }

    // ------------------------------------------------------------------ Configuration Studio

    /** Reads and changes the settings of the other Nexus plugins. */
    public dev.nexus.menus.config.ConfigEditor configEditor() {
        return configEditor;
    }

    public dev.nexus.menus.config.PresetService presets() {
        return presets;
    }

    private void controlCommand(Player player) {
        configEditor.load();
        presets.load();
        new dev.nexus.menus.config.ControlCenterMenu(this).open(player);
    }

    private void configCommand(dev.nexus.core.command.CommandContext ctx) {
        Player player = ctx.player();
        configEditor.load();
        if (configEditor.plugins().isEmpty()) {
            messages.send(player, "config.none");
            return;
        }
        if (ctx.size() == 0) {
            new dev.nexus.menus.config.ConfigPluginsMenu(this).open(player);
            return;
        }
        String wanted = ctx.arg(0);
        String name = configEditor.plugins().stream().filter(n -> n.equalsIgnoreCase(wanted)).findFirst().orElse(null);
        if (name == null) {
            messages.send(player, "config.unknown-plugin", dev.nexus.core.message.Placeholders.of("plugin", wanted,
                    "plugins", String.join(", ", configEditor.plugins())));
            return;
        }
        new dev.nexus.menus.config.ConfigSettingsMenu(this, name).parent(new dev.nexus.menus.config.ConfigPluginsMenu(this)).open(player);
    }

    // ------------------------------------------------------------------ GUI Studio

    /** Server-owner customisations of menus (GUI Studio). */
    public dev.nexus.menus.studio.MenuCustomizationStore studioStore() {
        return studioStore;
    }

    /** The menus GUI Studio can edit. */
    public dev.nexus.menus.studio.MenuRegistry studioRegistry() {
        return studioRegistry;
    }

    /** The player's unsaved work on {@code entry}, or a new session started from the saved customisation. */
    public dev.nexus.menus.studio.StudioSession studioSession(Player player, dev.nexus.menus.studio.MenuRegistry.Entry entry) {
        return studioSessions.computeIfAbsent(player.getUniqueId(), id -> new ConcurrentHashMap<>())
                .computeIfAbsent(entry.id(), id -> new dev.nexus.menus.studio.StudioSession(entry,
                        studioStore.find(entry.plugin(), entry.path()).orElse(null)));
    }

    public void dropStudioSession(Player player, dev.nexus.menus.studio.MenuRegistry.Entry entry) {
        Map<String, dev.nexus.menus.studio.StudioSession> mine = studioSessions.get(player.getUniqueId());
        if (mine != null) {
            mine.remove(entry.id());
        }
    }

    public void dropStudioSessions(Player player) {
        studioSessions.remove(player.getUniqueId());
    }

    private void studioCommand(dev.nexus.core.command.CommandContext ctx) {
        Player player = ctx.player();
        if (ctx.size() == 0) {
            if (studioRegistry.entries().isEmpty()) {
                messages.send(player, "studio.no-menus");
                return;
            }
            new dev.nexus.menus.studio.StudioPluginsMenu(this).open(player);
            if (!studioStore.errors().isEmpty()) {
                messages.send(player, "studio.errors-found", dev.nexus.core.message.Placeholders.of("count", studioStore.errors().size(),
                        "files", String.join(", ", studioStore.errors().keySet())));
            }
            return;
        }
        String verb = ctx.arg(0).toLowerCase(java.util.Locale.ROOT);
        if (verb.equals("import")) {
            if (ctx.size() != 2) {
                messages.send(player, "studio.usage");
                return;
            }
            studioImport(player, ctx.arg(1));
            return;
        }
        boolean restore = verb.equals("restore");
        boolean export = verb.equals("export");
        int offset = restore || export ? 1 : 0;
        if (ctx.size() != offset + 2) {
            messages.send(player, "studio.usage");
            return;
        }
        String pluginName = ctx.arg(offset);
        String menuName = ctx.arg(offset + 1);
        var entry = studioRegistry.findLoose(pluginName, menuName);
        if (entry.isEmpty()) {
            messages.send(player, "studio.unknown-menu", dev.nexus.core.message.Placeholders.of("plugin", pluginName, "menu", menuName));
            return;
        }
        if (export) {
            var source = entry.get();
            if (!studioStore.isCustomized(source.plugin(), source.path())) {
                messages.send(player, "studio.not-customised", dev.nexus.core.message.Placeholders.of("menu", source.path()));
                return;
            }
            getServer().getScheduler().runTaskAsynchronously(this, () -> {
                try {
                    String file = studioStore.export(source.plugin(), source.path());
                    getServer().getScheduler().runTask(this, () ->
                            messages.send(player, "studio.exported", dev.nexus.core.message.Placeholders.of("file", file)));
                } catch (java.io.IOException | RuntimeException e) {
                    getServer().getScheduler().runTask(this, () ->
                            messages.send(player, "studio.export-failed", dev.nexus.core.message.Placeholders.of("reason", String.valueOf(e.getMessage()))));
                }
            });
            return;
        }
        if (!restore) {
            dev.nexus.menus.studio.StudioEditorMenu.open(this, player, entry.get(), null);
            return;
        }
        var target = entry.get();
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                studioStore.restore(target.plugin(), target.path(), 0);
                getServer().getScheduler().runTask(this, () -> {
                    dropStudioSession(player, target);
                    messages.send(player, "studio.restored", dev.nexus.core.message.Placeholders.of("menu", target.path()));
                });
            } catch (java.io.IOException | RuntimeException e) {
                getServer().getScheduler().runTask(this, () ->
                        messages.send(player, "studio.restore-failed", dev.nexus.core.message.Placeholders.of("reason", String.valueOf(e.getMessage()))));
            }
        });
    }

    private void studioImport(Player player, String fileName) {
        getServer().getScheduler().runTaskAsynchronously(this, () -> {
            try {
                var exported = studioStore.readExport(fileName);
                var target = studioRegistry.find(exported.plugin(), exported.menu());
                if (target.isEmpty()) {
                    getServer().getScheduler().runTask(this, () -> messages.send(player, "studio.import-unknown-menu",
                            dev.nexus.core.message.Placeholders.of("plugin", exported.plugin(), "menu", exported.menu())));
                    return;
                }
                studioStore.save(exported.plugin(), exported.menu(), exported.customization());
                getServer().getScheduler().runTask(this, () -> {
                    dropStudioSession(player, target.get());
                    messages.send(player, "studio.imported", dev.nexus.core.message.Placeholders.of("file", fileName, "menu", exported.menu()));
                });
            } catch (java.io.IOException | RuntimeException e) {
                getServer().getScheduler().runTask(this, () ->
                        messages.send(player, "studio.import-failed", dev.nexus.core.message.Placeholders.of("reason", String.valueOf(e.getMessage()))));
            }
        });
    }

    private List<String> studioComplete(org.bukkit.command.CommandSender sender, String[] args) {
        if (args.length == 1) {
            List<String> out = new java.util.ArrayList<>(studioRegistry.plugins());
            out.addAll(List.of("restore", "export", "import"));
            return out;
        }
        if (args[0].equalsIgnoreCase("import")) {
            return args.length == 2 ? studioStore.exportNames() : List.of();
        }
        boolean verb = args[0].equalsIgnoreCase("restore") || args[0].equalsIgnoreCase("export");
        int pluginIndex = verb ? 1 : 0;
        if (args.length == pluginIndex + 1) {
            return studioRegistry.plugins();
        }
        if (args.length == pluginIndex + 2) {
            return studioRegistry.entries(args[pluginIndex]).stream().map(e -> e.path().substring(e.path().lastIndexOf('.') + 1)).toList();
        }
        return List.of();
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
