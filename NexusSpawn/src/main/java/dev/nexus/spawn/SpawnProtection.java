package dev.nexus.spawn;

import org.bukkit.Location;
import org.bukkit.entity.Player;

/** The protected area around the main spawn: a square of {@code protection.radius} blocks. */
public final class SpawnProtection {

    private final NexusSpawn plugin;

    public SpawnProtection(NexusSpawn plugin) {
        this.plugin = plugin;
    }

    public boolean enabled() {
        return plugin.settingsFile().getBoolean("protection.enabled", true);
    }

    public boolean flag(String name) {
        return enabled() && plugin.settingsFile().getBoolean("protection.flags." + name, true);
    }

    public boolean inside(Location loc) {
        if (!enabled() || loc == null || loc.getWorld() == null) {
            return false;
        }
        Spawn spawn = plugin.spawns().protectedSpawn();
        if (spawn == null || !spawn.location().world().equals(loc.getWorld().getName())) {
            return false;
        }
        int radius = plugin.settingsFile().getInt("protection.radius", 32);
        return Math.abs(loc.getBlockX() - spawn.location().blockX()) <= radius
                && Math.abs(loc.getBlockZ() - spawn.location().blockZ()) <= radius;
    }

    /** Whether a player may build here (outside spawn, or has the bypass permission). */
    public boolean canBuild(Player player, Location loc) {
        return !flag("build") || !inside(loc) || plugin.nexus().permissions().has(player, "nexusspawn.bypass.protection");
    }
}
