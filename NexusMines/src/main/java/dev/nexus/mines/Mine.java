package dev.nexus.mines;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.Bukkit;

/** One mine area and its state. Corners are inclusive block coordinates. */
public final class Mine {

    public final String id;
    public final String world;
    public final int minX;
    public final int minY;
    public final int minZ;
    public final int maxX;
    public final int maxY;
    public final int maxZ;
    public String table;
    public int resetMinutes;
    public int resetPercent;
    public double exitX;
    public double exitY;
    public double exitZ;
    public boolean hasExit;
    public long lastReset;
    public int mined;
    public volatile boolean resetting;

    public Mine(String id, String world, int x1, int y1, int z1, int x2, int y2, int z2, String table, int resetMinutes, int resetPercent) {
        this.id = id;
        this.world = world;
        this.minX = Math.min(x1, x2);
        this.minY = Math.min(y1, y2);
        this.minZ = Math.min(z1, z2);
        this.maxX = Math.max(x1, x2);
        this.maxY = Math.max(y1, y2);
        this.maxZ = Math.max(z1, z2);
        this.table = table;
        this.resetMinutes = resetMinutes;
        this.resetPercent = resetPercent;
    }

    public long volume() {
        return (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
    }

    public boolean contains(String w, int x, int y, int z) {
        return w.equals(world) && x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    public boolean contains(Location l) {
        return l.getWorld() != null && contains(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    public double minedFraction() {
        return Math.min(1.0, mined / (double) Math.max(1, volume()));
    }

    public Location exit() {
        World w = Bukkit.getWorld(world);
        if (w == null) {
            return null;
        }
        return hasExit ? new Location(w, exitX, exitY, exitZ) : null;
    }

    public Location center() {
        World w = Bukkit.getWorld(world);
        return w == null ? null : new Location(w, (minX + maxX) / 2.0 + 0.5, maxY + 1, (minZ + maxZ) / 2.0 + 0.5);
    }
}
