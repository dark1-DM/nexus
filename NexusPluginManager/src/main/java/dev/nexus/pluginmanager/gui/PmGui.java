package dev.nexus.pluginmanager.gui;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.pluginmanager.NexusPluginManager;
import dev.nexus.pluginmanager.ServerSnapshot;
import dev.nexus.pluginmanager.integration.ConflictDetector;
import dev.nexus.pluginmanager.integration.SupportLevel;
import dev.nexus.pluginmanager.scan.DependencyAnalyzer;
import dev.nexus.pluginmanager.scan.JarScanner;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Entry point of the NexusPluginManager GUI: opens the menus, checks permissions, and keeps slow work (reading plugin
 * jars, config folders and backup zips) off the main thread. Menus themselves only show data that is already loaded.
 * <p>
 * The GUI is read-only except for these actions, each behind its own permission and (when it changes or deletes
 * something) a confirmation menu: create a backup, restore a backup, delete a backup, clear recorded errors, run an
 * update check, and reload this plugin. It has no button that reloads, enables, disables or edits another plugin.
 */
public final class PmGui {

    /** Menu id to the permission needed to open it. Also the list of ids {@code /pm gui <id>} accepts. */
    public static final Map<String, String> MENU_PERMISSIONS = Map.ofEntries(
            Map.entry("main", "pluginmanager.use"),
            Map.entry("plugins", "pluginmanager.plugins"),
            Map.entry("integrations", "pluginmanager.integrations"),
            Map.entry("dependencies", "pluginmanager.dependencies"),
            Map.entry("errors", "pluginmanager.errors"),
            Map.entry("performance", "pluginmanager.performance"),
            Map.entry("configs", "pluginmanager.config"),
            Map.entry("backups", "pluginmanager.backup"),
            Map.entry("updates", "pluginmanager.updates"));

    private final NexusPluginManager plugin;
    private volatile GuiData cached;

    public PmGui(NexusPluginManager plugin) {
        this.plugin = plugin;
    }

    public NexusPluginManager plugin() {
        return plugin;
    }

    // ------------------------------------------------------------------ permissions

    public boolean allowed(Player player, String permission) {
        return plugin.nexus().permissions().has(player, permission);
    }

    /** Checks a permission; when it is missing the player is told and hears the error sound. Call on every action. */
    public boolean check(Player player, String permission) {
        if (allowed(player, permission)) {
            return true;
        }
        plugin.nexus().coreMessages().send(player, "general.no-permission");
        plugin.nexus().sounds().play(player, "error");
        return false;
    }

    // ------------------------------------------------------------------ templates and texts

    public MenuTemplate template(String id) {
        return MenuTemplate.from(plugin.menus().getSection(id));
    }

    /** A text from messages.yml under {@code gui.}. */
    public String text(String key) {
        return plugin.messages().text("gui." + key, key, null);
    }

    public void tell(Player player, String key, Placeholders placeholders) {
        plugin.messages().send(player, "gui." + key, placeholders);
    }

    public String level(SupportLevel level) {
        return plugin.messages().text("level." + level.name().toLowerCase(Locale.ROOT), level.name(), null);
    }

    /** Level of support text, including a hint when it is the recorded-test level. */
    public static Material levelMaterial(SupportLevel level) {
        return switch (level) {
            case NOT_INSTALLED -> Material.GRAY_STAINED_GLASS_PANE;
            case DETECTED -> Material.LIGHT_GRAY_CONCRETE;
            case CONNECTED -> Material.LIGHT_BLUE_CONCRETE;
            case PARTIAL -> Material.ORANGE_CONCRETE;
            case FULLY_TESTED -> Material.LIME_CONCRETE;
        };
    }

    public static ItemStack retype(ItemStack stack, Material material) {
        return ItemBuilder.retype(stack, material);
    }

    public String ago(long millis) {
        return plugin.nexus().time().formatSeconds(Math.max(0, millis / 1000));
    }

    // ------------------------------------------------------------------ data

    /**
     * Collects the server data the menus show and hands it to {@code done} on the main thread. Recent data (see
     * {@code gui.cache-seconds}) is reused. Only reading the jar files runs off the main thread.
     */
    public void loadData(boolean fresh, Consumer<GuiData> done) {
        GuiData now = cached;
        long maxAge = Math.max(0, plugin.settings().getInt("gui.cache-seconds", 20)) * 1000L;
        if (!fresh && now != null && System.currentTimeMillis() - now.builtAt() < maxAge) {
            done.accept(now);
            return;
        }
        var plugins = plugin.scanner().scanPlugins();
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            JarScanner.Result jars = plugin.scanner().scanJars();
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (!plugin.isEnabled()) {
                    return;
                }
                ServerSnapshot snapshot = new ServerSnapshot(plugins, jars.jars(), jars.unreadable(), java.time.Instant.now());
                GuiData data = new GuiData(snapshot, DependencyAnalyzer.analyze(snapshot),
                        plugin.integrations().evaluate(snapshot), ConflictDetector.detect(plugin.getServer(), snapshot),
                        System.currentTimeMillis());
                cached = data;
                done.accept(data);
            });
        });
    }

    /** The last collected data, or null. */
    public GuiData cachedData() {
        return cached;
    }

    /** Runs slow work off the main thread and hands the result (or the failure text) to the main thread. */
    public <T> void async(Work<T> work, Consumer<T> done, Consumer<String> failed) {
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            T result = null;
            String error = null;
            try {
                result = work.run();
            } catch (Exception e) {
                error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            T finalResult = result;
            String finalError = error;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (!plugin.isEnabled()) {
                    return;
                }
                if (finalError != null) {
                    failed.accept(finalError);
                } else {
                    done.accept(finalResult);
                }
            });
        });
    }

    // ------------------------------------------------------------------ opening

    /** Opens a menu by id after checking its permission (see {@link #open(Player, String, String, Menu)}). */
    public boolean open(Player player, String id, String argument) {
        return open(player, id, argument, null);
    }

    /**
     * Opens a menu by id after checking its permission. {@code argument} is a plugin name for "plugin" (the info page)
     * and an optional plugin filter for "errors", "backups" and "dependencies". {@code parent} is where its back button
     * leads (may be null). Returns false when the id is unknown or the player may not open it.
     */
    public boolean open(Player player, String id, String argument, Menu parent) {
        String key = id.toLowerCase(Locale.ROOT);
        String permission = key.equals("plugin") ? "pluginmanager.info" : MENU_PERMISSIONS.get(key);
        if (permission == null) {
            return false;
        }
        if (!check(player, permission)) {
            return false;
        }
        switch (key) {
            case "performance" -> show(new PerformanceMenu(this), parent, player);
            case "updates" -> show(new UpdatesMenu(this), parent, player);
            case "errors" -> show(new ErrorsMenu(this, argument), parent, player);
            case "backups" -> backups(player, argument, parent);
            case "configs" -> {
                if (argument == null || argument.isBlank()) {
                    loadData(false, data -> show(new ConfigPluginsMenu(this, data), parent, player));
                } else {
                    configFiles(player, argument, parent);
                }
            }
            case "main" -> loadData(false, data -> show(new MainMenu(this, data), parent, player));
            case "plugins" -> loadData(false, data -> show(new PluginsMenu(this, data), parent, player));
            case "integrations" -> loadData(false, data -> show(new IntegrationsMenu(this, data), parent, player));
            case "dependencies" -> loadData(false, data -> show(new DependenciesMenu(this, data, argument), parent, player));
            case "plugin" -> loadData(false, data -> {
                var info = data.plugin(argument == null ? "" : argument);
                if (info.isEmpty()) {
                    tell(player, "no-such-plugin", Placeholders.of("name", String.valueOf(argument)));
                    return;
                }
                show(new PluginInfoMenu(this, data, info.get()), parent, player);
            });
            default -> {
                return false;
            }
        }
        return true;
    }

    /** Opens {@code menu} for the player with {@code parent} behind its back button. */
    public void show(Menu menu, Menu parent, Player player) {
        if (!player.isOnline()) {
            return;
        }
        menu.parent(parent);
        menu.open(player);
    }

    /** Lists the files of a plugin's data folder off the main thread, then opens the file menu. */
    public void configFiles(Player player, String pluginName, Menu parent) {
        var found = java.util.Arrays.stream(plugin.getServer().getPluginManager().getPlugins())
                .filter(p -> p.getName().equalsIgnoreCase(pluginName)).findFirst();
        if (found.isEmpty()) {
            tell(player, "no-such-plugin", Placeholders.of("name", pluginName));
            return;
        }
        String name = found.get().getName();
        java.nio.file.Path folder = found.get().getDataFolder().toPath();
        int maxFiles = Math.max(1, plugin.settings().getInt("gui.max-config-files", 500));
        long maxBytes = plugin.settings().getInt("backups.max-file-kb", 2048) * 1024L;
        async(() -> dev.nexus.pluginmanager.config.ConfigScanner.scan(folder, maxFiles, maxBytes),
                result -> show(new ConfigFilesMenu(this, name, folder, result), parent, player),
                error -> tell(player, "failed", Placeholders.of("message", error)));
    }

    /** Loads the backup list off the main thread, then opens the backup menu. */
    public void backups(Player player, String pluginFilter, Menu parent) {
        async(() -> plugin.backups().list(pluginFilter == null || pluginFilter.isBlank() ? null : pluginFilter),
                list -> show(new BackupsMenu(this, list, pluginFilter), parent, player), error -> tell(player, "failed", Placeholders.of("message", error)));
    }

    /** Slow work; may throw. */
    @FunctionalInterface
    public interface Work<T> {
        T run() throws Exception;
    }

    /** Guard so a button that starts slow work cannot be clicked twice before it finishes. */
    public static final class Busy {
        private final AtomicBoolean flag = new AtomicBoolean();

        public boolean tryStart() {
            return flag.compareAndSet(false, true);
        }

        public void finish() {
            flag.set(false);
        }
    }
}
