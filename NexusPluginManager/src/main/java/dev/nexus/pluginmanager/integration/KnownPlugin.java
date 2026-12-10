package dev.nexus.pluginmanager.integration;

import java.util.List;

/**
 * A plugin from the server owner's inventory.
 *
 * @param id            identifier used in config files and in {@code /pm integrations <id>}
 * @param pluginNames   exact names the plugin reports to the server
 * @param namePrefixes  loaded plugins whose names start with one of these also belong to this entry (add-on modules)
 * @param nameVerified  true when the name was read from the plugin's own plugin.yml; false when it is an expectation
 * @param nexusName     the name NexusCore's own integration list uses for it, or an empty string
 */
public record KnownPlugin(String id, List<String> pluginNames, List<String> namePrefixes, boolean nameVerified,
                          String nexusName) {

    public KnownPlugin {
        pluginNames = List.copyOf(pluginNames);
        namePrefixes = List.copyOf(namePrefixes);
    }
}
