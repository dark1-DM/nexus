package dev.nexus.spawn;

import dev.nexus.core.config.ConfigFile;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The protected area around the main spawn: a square of {@code protection.radius} blocks. Settings are read once on
 * load and reload (not on every event). With NexusWorld installed, the protection is moved into a NexusWorld region
 * called {@code spawn} once (Stage 5) and NexusWorld enforces it from then on.
 */
public final class SpawnProtection {

    public static final String REGION_ID = "spawn";

    /** Cached settings (protection and void rescue). */
    public record Settings(boolean enabled, int radius, Map<String, Boolean> flags, boolean migrated,
                    boolean voidRescue, int voidDepth, Set<String> voidWorlds) {

        static Settings from(ConfigFile c) {
            Map<String, Boolean> flags = new LinkedHashMap<>();
            for (String f : List.of("build", "pvp", "damage", "hunger", "hostile-mobs", "explosions")) {
                flags.put(f, c.getBoolean("protection.flags." + f, true));
            }
            return new Settings(c.getBoolean("protection.enabled", true), c.getInt("protection.radius", 32),
                    Map.copyOf(flags), c.getBoolean("protection.migrated-to-nexusworld", false),
                    c.getBoolean("void-rescue.enabled", true), c.getInt("void-rescue.depth", 10),
                    Set.copyOf(c.getStringList("void-rescue.worlds")));
        }
    }

    private final NexusSpawn plugin;
    private volatile Settings settings;

    public SpawnProtection(NexusSpawn plugin) {
        this.plugin = plugin;
        reload();
    }

    public void reload() {
        settings = Settings.from(plugin.settingsFile());
    }

    public Settings settings() {
        return settings;
    }

    /** True while NexusSpawn itself enforces protection (not handed to NexusWorld). */
    public boolean enabled() {
        Settings s = settings;
        return s.enabled() && !(s.migrated() && plugin.nexus().regions().available());
    }

    /** True when NexusWorld protects the spawn instead of NexusSpawn. */
    public boolean handledByRegions() {
        Settings s = settings;
        return s.enabled() && s.migrated() && plugin.nexus().regions().available();
    }

    public boolean flag(String name) {
        return enabled() && settings.flags().getOrDefault(name, true);
    }

    public boolean inside(Location loc) {
        if (loc == null || loc.getWorld() == null) {
            return false;
        }
        if (handledByRegions()) {
            return plugin.nexus().regions().regionsAt(loc).stream().anyMatch(r -> r.id().equals(REGION_ID));
        }
        if (!enabled()) {
            return false;
        }
        Spawn spawn = plugin.spawns().protectedSpawn();
        if (spawn == null || !spawn.location().world().equals(loc.getWorld().getName())) {
            return false;
        }
        int radius = settings.radius();
        return Math.abs(loc.getBlockX() - spawn.location().blockX()) <= radius
                && Math.abs(loc.getBlockZ() - spawn.location().blockZ()) <= radius;
    }

    /** Whether a player may build here (outside spawn, or has the bypass permission). */
    public boolean canBuild(Player player, Location loc) {
        return !flag("build") || !inside(loc) || plugin.nexus().permissions().has(player, "nexusspawn.bypass.protection");
    }

    /**
     * Moves the spawn protection into a NexusWorld region (once): the square around the main spawn, all heights,
     * with the enabled protection flags as deny flags. Returns true when it moved now.
     */
    public boolean migrateToRegions() {
        Settings s = settings;
        if (!s.enabled() || s.migrated() || !plugin.nexus().regions().available()) {
            return false;
        }
        Spawn spawn = plugin.spawns().protectedSpawn();
        World world = spawn == null ? null : plugin.getServer().getWorld(spawn.location().world());
        if (world == null) {
            return false; // no spawn yet: moved after /setspawn
        }
        Map<String, Boolean> flags = new LinkedHashMap<>();
        if (s.flags().get("build")) {
            flags.put("build", false);
            flags.put("break", false);
        }
        for (String f : List.of("pvp", "damage", "hunger", "hostile-mobs", "explosions")) {
            if (s.flags().get(f)) {
                flags.put(f, false);
            }
        }
        int priority = 20;
        org.bukkit.plugin.Plugin nw = plugin.getServer().getPluginManager().getPlugin("NexusWorld");
        if (nw instanceof org.bukkit.plugin.java.JavaPlugin jp) {
            priority = jp.getConfig().getInt("migration.spawn-priority", 20);
        }
        int x = spawn.location().blockX();
        int z = spawn.location().blockZ();
        int r = s.radius();
        boolean created = plugin.nexus().regions().define(new dev.nexus.core.region.RegionSpec(REGION_ID, world.getName(),
                x - r, world.getMinHeight(), z - r, x + r, world.getMaxHeight() - 1, z + r, priority, flags,
                null, null, "NexusSpawn migration"));
        plugin.settingsFile().set("protection.migrated-to-nexusworld", true);
        plugin.settingsFile().save();
        reload();
        plugin.getLogger().info(created ? "Spawn protection moved to the NexusWorld region '" + REGION_ID + "' (" + flags.keySet() + ")."
                : "A NexusWorld region '" + REGION_ID + "' already exists; it now protects the spawn.");
        plugin.nexus().audit().record(null, "CONSOLE", plugin.getName(), "migrate.spawn-protection", "NexusWorld",
                world.getName() + "/" + REGION_ID);
        return true;
    }
}
