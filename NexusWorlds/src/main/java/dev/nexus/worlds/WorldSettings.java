package dev.nexus.worlds;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Difficulty;

import java.util.List;
import java.util.Locale;

/** Plugin-wide settings from config.yml. */
public record WorldSettings(String serverId, int maxWorlds, List<String> reservedPrefixes, Difficulty defaultDifficulty, boolean defaultStructures,
                            boolean defaultPvp, boolean defaultAutoload, int loadIntervalTicks, boolean teleportCheckSafe, int teleportDelay,
                            int keepBackups, long minFreeBytes, int confirmSeconds, String fallbackWorld) {

    public static WorldSettings from(ConfigFile c, String defaultServerId) {
        String id = c.getString("server-id", "");
        Difficulty d = CreateArgs.difficulty(c.getString("defaults.difficulty", "normal"));
        return new WorldSettings(id.isBlank() ? defaultServerId : id, Math.max(1, c.getInt("limits.max-worlds", 20)),
                c.getStringList("names.reserved-prefixes").stream().map(s -> s.toLowerCase(Locale.ROOT)).toList(),
                d == null ? Difficulty.NORMAL : d, c.getBoolean("defaults.structures", true), c.getBoolean("defaults.pvp", true),
                c.getBoolean("defaults.autoload", true), Math.max(1, c.getInt("startup.load-interval-ticks", 20)),
                c.getBoolean("teleport.check-safe", true), Math.max(0, c.getInt("teleport.delay-seconds", 0)), Math.max(1, c.getInt("backups.keep-per-world", 5)),
                (long) (c.getDouble("backups.min-free-mb", 512) * 1024 * 1024), Math.max(5, c.getInt("confirm.seconds", 30)),
                c.getString("return.fallback-world", ""));
    }
}
