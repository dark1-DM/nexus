package dev.nexus.pluginmanager.integration;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.pluginmanager.PluginInfo;
import dev.nexus.pluginmanager.ServerSnapshot;
import org.bukkit.Server;

/**
 * What an adapter may use: the server, the Nexus API, the snapshot and the plugin it is checking.
 *
 * @param server    the server
 * @param nexus     the NexusCore API
 * @param snapshot  a current snapshot of all plugins
 * @param installed the installed plugin this adapter is checking (the first of its plugin names that is loaded)
 */
public record AdapterContext(Server server, NexusAPI nexus, ServerSnapshot snapshot, PluginInfo installed) {
}
