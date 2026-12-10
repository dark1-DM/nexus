package dev.nexus.pluginmanager.scan;

import dev.nexus.core.command.NexusCommand;
import dev.nexus.pluginmanager.PluginInfo;
import dev.nexus.pluginmanager.ServerSnapshot;
import io.papermc.paper.plugin.configuration.PluginMeta;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Builds a {@link ServerSnapshot} from the server's plugin manager, command map and the jars in the plugins folder.
 * Everything is read through Bukkit/Paper API; no plugin is called into except for its name, version and metadata.
 */
public final class PluginScanner {

    private final Server server;
    private final File pluginsFolder;

    /**
     * @param server        the server to read
     * @param pluginsFolder where plugin jars live (normally the parent of any plugin's data folder)
     */
    public PluginScanner(Server server, File pluginsFolder) {
        this.server = server;
        this.pluginsFolder = pluginsFolder;
    }

    /** Takes a new snapshot. Call on the main thread: the command map and plugin list are not thread-safe. */
    public ServerSnapshot scan() {
        JarScanner.Result jars = JarScanner.scan(pluginsFolder);
        return new ServerSnapshot(scanPlugins(), jars.jars(), jars.unreadable(), Instant.now());
    }

    /** Reads the plugin jars on disk. Touches files only, so it may run off the main thread. */
    public JarScanner.Result scanJars() {
        return JarScanner.scan(pluginsFolder);
    }

    /** Only the loaded plugins (no jar files are read). Main thread only. */
    public List<PluginInfo> scanPlugins() {
        Map<String, Set<String>> commandsByPlugin = commandsByPlugin();
        List<PluginInfo> plugins = new ArrayList<>();
        Plugin[] loaded = server.getPluginManager().getPlugins();
        for (int i = 0; i < loaded.length; i++) {
            plugins.add(describe(loaded[i], i, commandsByPlugin.getOrDefault(loaded[i].getName(), Set.of())));
        }
        return plugins;
    }

    private PluginInfo describe(Plugin plugin, int index, Set<String> commands) {
        PluginMeta meta = plugin.getPluginMeta();
        Set<String> permissions = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (Permission permission : orEmpty(meta.getPermissions())) {
            permissions.add(permission.getName());
        }
        String main = meta.getMainClass() == null ? "" : meta.getMainClass();
        return new PluginInfo(plugin.getName(), meta.getVersion(), plugin.isEnabled(), main.startsWith("dev.nexus."),
                main, nullToEmpty(meta.getAPIVersion()), nullToEmpty(meta.getDescription()), nullToEmpty(meta.getWebsite()),
                orEmpty(meta.getAuthors()), orEmpty(meta.getPluginDependencies()), orEmpty(meta.getPluginSoftDependencies()),
                orEmpty(meta.getLoadBeforePlugins()), orEmpty(meta.getProvidedPlugins()), List.copyOf(commands),
                List.copyOf(permissions), index);
    }

    /** Command names grouped by the plugin that owns them; prefixed duplicates in the map are counted once. */
    private Map<String, Set<String>> commandsByPlugin() {
        Map<String, Set<String>> out = new java.util.HashMap<>();
        Set<Command> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Command command : server.getCommandMap().getKnownCommands().values()) {
            if (!seen.add(command)) {
                continue;
            }
            String owner = null;
            if (command instanceof NexusCommand nexus) {
                owner = nexus.plugin().getName();
            } else if (command instanceof PluginIdentifiableCommand pic) {
                owner = pic.getPlugin().getName();
            }
            if (owner != null) {
                out.computeIfAbsent(owner, k -> new TreeSet<>(String.CASE_INSENSITIVE_ORDER))
                        .add(command.getName().toLowerCase(Locale.ROOT));
            }
        }
        return out;
    }

    private static <T> List<T> orEmpty(List<T> list) {
        return list == null ? List.of() : list;
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
