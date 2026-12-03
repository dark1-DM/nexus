package dev.nexus.core.api;

import org.bukkit.plugin.Plugin;

/**
 * A Nexus plugin registered with NexusCore. Registration makes it show up in {@code /nexus modules}
 * and lets {@code /nexus reload <module>} reload it.
 *
 * @param plugin   the plugin
 * @param id       short lower-case id, e.g. {@code homes}
 * @param reloader reloads the plugin's configuration and messages
 */
@dev.nexus.core.api.ApiStatus.Stable
public record NexusModule(Plugin plugin, String id, Runnable reloader) {

    public String name() {
        return plugin.getName();
    }

    public String version() {
        return plugin.getPluginMeta().getVersion();
    }
}
