package dev.nexus.core.config;

import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Loads and caches {@link ConfigFile}s for any Nexus plugin.
 */
public final class ConfigService {

    private final Map<String, ConfigFile> files = new ConcurrentHashMap<>();

    /**
     * Loads (or returns the cached) YAML file at {@code path} inside the plugin's data folder.
     * A bundled resource at the same path is used as the default.
     */
    public ConfigFile load(Plugin plugin, String path) {
        return files.computeIfAbsent(plugin.getName() + ":" + path, k -> new ConfigFile(plugin, path));
    }

    /**
     * Like {@link #load(Plugin, String)}, applying {@code migrations} the user's file doesn't have yet (see
     * {@link ConfigMigration}). Only the first load of a file registers its migrations.
     * @since 2.0
     */
    public ConfigFile load(Plugin plugin, String path, java.util.List<ConfigMigration> migrations) {
        return files.computeIfAbsent(plugin.getName() + ":" + path, k -> new ConfigFile(plugin, path, true, migrations));
    }

    /**
     * Loads a content file (kits, crates, quests, shop items...). Like {@link #load} but the bundled default is only
     * copied when the file doesn't exist; it is never merged back in, so deleted entries stay deleted.
     */
    public ConfigFile loadContent(Plugin plugin, String path) {
        return files.computeIfAbsent(plugin.getName() + ":" + path, k -> new ConfigFile(plugin, path, false));
    }

    /** Reloads every file a plugin has loaded through this service. */
    public void reloadAll(Plugin plugin) {
        String prefix = plugin.getName() + ":";
        files.forEach((key, file) -> {
            if (key.startsWith(prefix)) {
                file.reload();
            }
        });
    }

    /** Files of a plugin whose last load failed, as "path (problem)"; empty when all loaded fine. */
    public java.util.List<String> errors(Plugin plugin) {
        String prefix = plugin.getName() + ":";
        java.util.List<String> out = new java.util.ArrayList<>();
        files.forEach((key, file) -> {
            if (key.startsWith(prefix) && file.error() != null) {
                out.add(key.substring(prefix.length()) + " (" + file.error() + ")");
            }
        });
        java.util.Collections.sort(out);
        return out;
    }

    /** Forgets a plugin's files (called when it disables). */
    public void unload(Plugin plugin) {
        String prefix = plugin.getName() + ":";
        files.keySet().removeIf(key -> key.startsWith(prefix));
    }
}
