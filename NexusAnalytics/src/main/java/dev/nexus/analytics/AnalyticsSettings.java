package dev.nexus.analytics;

import dev.nexus.core.config.ConfigFile;

import java.time.ZoneId;

/** Values from config.yml. */
public record AnalyticsSettings(ZoneId zone, int sampleSeconds, int keepDays, boolean trackCommands, boolean trackChat, boolean trackDeaths,
                                int maxCounterNames, String serverId) {

    public static AnalyticsSettings from(ConfigFile f, String defaultServer) {
        ZoneId zone;
        try {
            zone = ZoneId.of(f.getString("zone", "UTC"));
        } catch (RuntimeException e) {
            zone = ZoneId.of("UTC");
        }
        String id = f.getString("server-id", "");
        return new AnalyticsSettings(zone, Math.max(10, f.getInt("sample-seconds", 60)), Math.max(1, f.getInt("keep-days", 90)),
                f.getBoolean("track.commands", true), f.getBoolean("track.chat", true), f.getBoolean("track.deaths", true),
                Math.max(10, f.getInt("max-counter-names", 200)), id.isBlank() ? defaultServer : id);
    }
}
