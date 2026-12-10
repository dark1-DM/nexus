package dev.nexus.network;

import dev.nexus.core.config.ConfigFile;

import java.util.List;

/** Values from config.yml. {@code secret} is never logged. */
public record NetworkSettings(String serverId, String group, List<String> tags, String connectHost, int connectPort,
                              String secret, int heartbeatSeconds, int staleSeconds, int pollMinMillis, int pollMaxMillis,
                              int messageTtlSeconds, int maxPayload, int maxSkewSeconds, boolean kickInMaintenance,
                              String maintenanceMessage) {

    public static NetworkSettings from(ConfigFile f, String fallbackId) {
        String id = f.getString("server.id", "").trim();
        if (id.isEmpty() || !id.matches("[A-Za-z0-9_-]{1,32}")) {
            id = fallbackId;
        }
        return new NetworkSettings(id, f.getString("server.group", "default"), f.getStringList("server.tags"),
                f.getString("server.connect-host", ""), f.getInt("server.connect-port", 25565), f.getString("security.secret", ""),
                Math.max(2, f.getInt("registry.heartbeat-seconds", 5)), Math.max(6, f.getInt("registry.stale-seconds", 20)),
                Math.max(250, f.getInt("bus.poll-min-millis", 250)), Math.max(250, f.getInt("bus.poll-max-millis", 2000)),
                Math.max(10, f.getInt("bus.message-ttl-seconds", 120)), Math.max(256, f.getInt("bus.max-payload-bytes", 16384)),
                Math.max(5, f.getInt("security.max-clock-skew-seconds", 60)), f.getBoolean("maintenance.kick-on-enable", false),
                f.getString("maintenance.message", "<red>This server is in maintenance."));
    }
}
