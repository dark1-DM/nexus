package dev.nexus.pluginmanager;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * A point-in-time, read-only picture of the server's plugins. Taking one touches nothing and changes nothing;
 * a new one is taken whenever a command or menu needs current data.
 *
 * @param plugins        every plugin the server has loaded, in the order the server reports them
 * @param jars           descriptors read from the jar files in the plugins folder
 * @param unreadableJars jar files whose descriptor could not be read
 * @param takenAt        when the snapshot was taken
 */
public record ServerSnapshot(List<PluginInfo> plugins, List<JarDescriptor> jars, List<String> unreadableJars,
                             Instant takenAt) {

    public ServerSnapshot {
        plugins = List.copyOf(plugins);
        jars = List.copyOf(jars);
        unreadableJars = List.copyOf(unreadableJars);
    }

    /** Exact (case-insensitive) match on the plugin name. */
    public Optional<PluginInfo> exact(String name) {
        return plugins.stream().filter(p -> p.name().equalsIgnoreCase(name)).findFirst();
    }

    /** Plugins whose name starts with the text (case-insensitive), used to resolve abbreviations. */
    public List<PluginInfo> startingWith(String text) {
        String needle = text.toLowerCase(Locale.ROOT);
        return plugins.stream().filter(p -> p.name().toLowerCase(Locale.ROOT).startsWith(needle)).toList();
    }

    /** True when a loaded plugin has this name or provides it. */
    public boolean has(String name) {
        return plugins.stream().anyMatch(p -> p.name().equalsIgnoreCase(name)
                || p.provides().stream().anyMatch(n -> n.equalsIgnoreCase(name)));
    }

    /** The loaded plugin with this name, or the one that provides it. */
    public Optional<PluginInfo> resolve(String name) {
        Optional<PluginInfo> direct = exact(name);
        if (direct.isPresent()) {
            return direct;
        }
        return plugins.stream().filter(p -> p.provides().stream().anyMatch(n -> n.equalsIgnoreCase(name))).findFirst();
    }
}
