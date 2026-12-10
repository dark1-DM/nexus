package dev.nexus.network;

import java.util.Set;

/**
 * One server of the network as stored in the registry.
 *
 * @param online whether the last heartbeat is recent enough
 */
public record ServerInfo(String id, String group, Set<String> tags, String host, int port, boolean maintenance,
                         int players, int maxPlayers, double tps, String version, long lastHeartbeat, boolean online) {
}
