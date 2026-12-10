package dev.nexus.pluginmanager;

import java.util.List;

/**
 * An immutable description of one plugin the server has loaded, read from the server's own plugin metadata.
 * Nothing in it is guessed: every field comes from the plugin's descriptor or from Bukkit's plugin manager.
 *
 * @param name         plugin name as the server reports it (this can differ from the jar or project name)
 * @param version      plugin version string
 * @param enabled      whether the plugin is currently enabled
 * @param nexus        true when the plugin's main class is in {@code dev.nexus}
 * @param mainClass    main class from the descriptor
 * @param apiVersion   declared api-version, or an empty string
 * @param description  description from the descriptor, or an empty string
 * @param website      website from the descriptor, or an empty string
 * @param authors      authors from the descriptor
 * @param hardDepends  plugins that must be present ({@code depend})
 * @param softDepends  plugins loaded first when present ({@code softdepend})
 * @param loadBefore   plugins this one asks to be loaded before
 * @param provides     extra plugin names this plugin stands in for
 * @param commands     command names registered by this plugin, sorted
 * @param permissions  permission nodes declared in the descriptor, sorted
 * @param loadIndex    position in the order the server reports its plugins (0 is first)
 */
public record PluginInfo(String name, String version, boolean enabled, boolean nexus, String mainClass,
                         String apiVersion, String description, String website, List<String> authors,
                         List<String> hardDepends, List<String> softDepends, List<String> loadBefore,
                         List<String> provides, List<String> commands, List<String> permissions, int loadIndex) {

    public PluginInfo {
        authors = List.copyOf(authors);
        hardDepends = List.copyOf(hardDepends);
        softDepends = List.copyOf(softDepends);
        loadBefore = List.copyOf(loadBefore);
        provides = List.copyOf(provides);
        commands = List.copyOf(commands);
        permissions = List.copyOf(permissions);
    }
}
