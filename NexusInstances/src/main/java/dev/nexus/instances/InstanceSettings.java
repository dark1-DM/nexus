package dev.nexus.instances;

import dev.nexus.core.config.ConfigFile;

/** Plugin-wide settings from config.yml. */
public record InstanceSettings(String serverId, String worldPrefix, int maxActive, int queueMax, int createIntervalTicks, int copyThreads,
                               long diskQuotaBytes, int defaultTtlMinutes, int defaultIdleSeconds, boolean autoCloseEmpty,
                               String fallbackWorld, int joinWaitSeconds) {

    public static InstanceSettings from(ConfigFile c, String defaultServerId) {
        String id = c.getString("server-id", "");
        return new InstanceSettings(id.isBlank() ? defaultServerId : id,
                c.getString("world-prefix", "nxi_").toLowerCase(),
                Math.max(1, c.getInt("limits.max-active", 20)), Math.max(0, c.getInt("limits.queue-size", 20)),
                Math.max(1, c.getInt("budget.create-interval-ticks", 40)), Math.max(1, c.getInt("budget.copy-threads", 2)),
                (long) (c.getDouble("limits.disk-quota-mb", 2048) * 1024 * 1024),
                c.getInt("defaults.ttl-minutes", 120), c.getInt("defaults.idle-seconds", 120), c.getBoolean("defaults.close-when-empty", true),
                c.getString("return.fallback-world", ""), Math.max(5, c.getInt("limits.join-wait-seconds", 60)));
    }
}
