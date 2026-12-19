package dev.nexus.menus.studio;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.config.ConfigFile;
import org.bukkit.configuration.ConfigurationSection;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Finds the menus GUI Studio can edit. A menu is any section of a plugin's {@code menus.yml} that has a
 * {@code layout} (or a {@code layout-preset}), so every plugin that builds its menus with
 * {@link dev.nexus.menus.MenuTemplate} is listed without registering anything. A plugin that wants to keep a menu
 * out of the editor calls {@link #hide}.
 */
public final class MenuRegistry {

    /** Top-level sections of a menus.yml that hold shared parts, not menus. */
    private static final Set<String> NOT_MENUS = Set.of("presets", "layout-presets", "sounds", "status");

    /** One editable menu. {@code path} is the section path inside menus.yml, e.g. {@code menus.homes}. */
    public record Entry(String plugin, String path, ConfigurationSection section) {
        public String id() {
            return plugin + ":" + path;
        }

        /** A readable label: the last part of the path with dashes as spaces. */
        public String label() {
            String last = path.substring(path.lastIndexOf('.') + 1);
            return last.replace('-', ' ').replace('_', ' ');
        }
    }

    private final Set<String> hidden = ConcurrentHashMap.newKeySet();

    /** Keeps {@code path} of {@code pluginName}'s menus.yml out of GUI Studio. */
    public void hide(String pluginName, String path) {
        hidden.add(pluginName + ":" + path);
    }

    public List<Entry> entries() {
        List<Entry> out = new ArrayList<>();
        if (!Nexus.isAvailable()) {
            return out;
        }
        for (ConfigFile file : Nexus.api().configs().all()) {
            if (!isMenusFile(file)) {
                continue;
            }
            collect(file.plugin().getName(), file.raw(), "", out, 0);
        }
        out.removeIf(e -> hidden.contains(e.id()));
        out.sort(Comparator.comparing(Entry::plugin, String.CASE_INSENSITIVE_ORDER).thenComparing(Entry::path));
        return out;
    }

    public List<String> plugins() {
        return new ArrayList<>(new java.util.TreeSet<>(entries().stream().map(Entry::plugin).toList()));
    }

    public List<Entry> entries(String plugin) {
        return entries().stream().filter(e -> e.plugin().equalsIgnoreCase(plugin)).toList();
    }

    public Optional<Entry> find(String plugin, String path) {
        return entries().stream().filter(e -> e.plugin().equalsIgnoreCase(plugin) && e.path().equalsIgnoreCase(path)).findFirst();
    }

    /**
     * Matches a menu by a short name too: {@code homes} finds {@code menus.homes}, and by its last path part when that
     * is unique inside the plugin.
     */
    public Optional<Entry> findLoose(String plugin, String name) {
        Optional<Entry> exact = find(plugin, name);
        if (exact.isPresent()) {
            return exact;
        }
        String wanted = name.toLowerCase(Locale.ROOT);
        List<Entry> hits = entries(plugin).stream().filter(e -> e.path().toLowerCase(Locale.ROOT).endsWith("." + wanted)).toList();
        return hits.size() == 1 ? Optional.of(hits.get(0)) : Optional.empty();
    }

    private static boolean isMenusFile(ConfigFile file) {
        return file.path().equals("menus.yml") && file.plugin() != null;
    }

    private static void collect(String plugin, ConfigurationSection parent, String prefix, List<Entry> out, int depth) {
        if (depth > 3) {
            return;
        }
        for (String key : new HashSet<>(parent.getKeys(false))) {
            if (depth == 0 && NOT_MENUS.contains(key)) {
                continue;
            }
            ConfigurationSection child = parent.getConfigurationSection(key);
            if (child == null) {
                continue;
            }
            String path = prefix.isEmpty() ? key : prefix + "." + key;
            if (child.isList("layout") || child.isString("layout-preset")) {
                out.add(new Entry(plugin, path, child));
            } else {
                collect(plugin, child, path, out, depth + 1);
            }
        }
    }

    /** The plugin whose menus.yml holds {@code section}, or null when it is not from a Nexus-loaded menus.yml. */
    public static String ownerOf(ConfigurationSection section) {
        if (!Nexus.isAvailable()) {
            return null;
        }
        for (ConfigFile file : Nexus.api().configs().all()) {
            if (isMenusFile(file) && file.raw() == section.getRoot()) {
                return file.plugin().getName();
            }
        }
        return null;
    }
}
