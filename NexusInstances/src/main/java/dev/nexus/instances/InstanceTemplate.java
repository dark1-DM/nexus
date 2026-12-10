package dev.nexus.instances;

import org.bukkit.Difficulty;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** One kind of instance, from templates.yml. */
public record InstanceTemplate(String name, String display, String source, World.Environment environment, String generator,
                               int maxPlayers, int poolSize, int ttlMinutes, int idleSeconds,
                               double spawnX, double spawnY, double spawnZ, float spawnYaw,
                               boolean pvp, boolean mobs, Long fixedTime, Boolean storm, Difficulty difficulty,
                               Map<String, String> gamerules) {

    public static InstanceTemplate from(String name, ConfigurationSection s, InstanceSettings defaults) {
        World.Environment env;
        try {
            env = World.Environment.valueOf(s.getString("environment", "NORMAL").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            env = World.Environment.NORMAL;
        }
        Difficulty diff;
        try {
            diff = Difficulty.valueOf(s.getString("difficulty", "NORMAL").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            diff = Difficulty.NORMAL;
        }
        Map<String, String> rules = new LinkedHashMap<>();
        ConfigurationSection gr = s.getConfigurationSection("gamerules");
        if (gr != null) {
            for (String k : gr.getKeys(false)) {
                rules.put(k, String.valueOf(gr.get(k)));
            }
        }
        return new InstanceTemplate(name.toLowerCase(Locale.ROOT), s.getString("display", name), s.getString("source", ""), env,
                s.getString("generator", s.getString("source", "").isBlank() ? "void" : "template").toLowerCase(Locale.ROOT),
                Math.max(1, s.getInt("max-players", 8)), Math.max(0, s.getInt("pool-size", 0)),
                s.getInt("ttl-minutes", defaults.defaultTtlMinutes()), s.getInt("idle-seconds", defaults.defaultIdleSeconds()),
                s.getDouble("spawn.x", 0.5), s.getDouble("spawn.y", 80), s.getDouble("spawn.z", 0.5), (float) s.getDouble("spawn.yaw", 0),
                s.getBoolean("pvp", false), s.getBoolean("mobs", false),
                s.contains("time") ? s.getLong("time") : null, s.contains("storm") ? s.getBoolean("storm") : null, diff, rules);
    }
}
