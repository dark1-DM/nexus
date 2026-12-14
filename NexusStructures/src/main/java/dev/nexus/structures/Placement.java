package dev.nexus.structures;

import org.bukkit.Location;
import org.bukkit.World;

/**
 * One structure standing in a world. {@code x, y, z} is the minimum corner of the footprint; {@code width, height, depth}
 * are the footprint sizes after the turn.
 */
public record Placement(long id, String template, String world, int x, int y, int z, int rotation, int mirror, int width, int height,
                        int depth, String state, String source, String placedBy, long createdAt, long regenAt, int blocks, String region) {

    public static final String PLACING = "PLACING";
    public static final String PLACED = "PLACED";
    public static final String UNDOING = "UNDOING";
    public static final String REGEN = "REGEN";
    public static final String UNDONE = "UNDONE";

    public boolean standing() {
        return PLACED.equals(state) || REGEN.equals(state);
    }

    public int maxX() {
        return x + width - 1;
    }

    public int maxY() {
        return y + height - 1;
    }

    public int maxZ() {
        return z + depth - 1;
    }

    public Location center(World w) {
        return new Location(w, x + width / 2.0, y, z + depth / 2.0);
    }

    public boolean overlaps(String otherWorld, int minX, int minZ, int maxX, int maxZ, int minY, int maxY) {
        return world.equals(otherWorld) && minX <= maxX() && maxX >= x && minZ <= maxZ() && maxZ >= z && minY <= maxY() && maxY >= y;
    }

    public Placement withState(String newState) {
        return new Placement(id, template, world, x, y, z, rotation, mirror, width, height, depth, newState, source, placedBy, createdAt,
                regenAt, blocks, region);
    }

    public Placement withRegen(long at) {
        return new Placement(id, template, world, x, y, z, rotation, mirror, width, height, depth, state, source, placedBy, createdAt, at,
                blocks, region);
    }

    public Placement withRegion(String regionId) {
        return new Placement(id, template, world, x, y, z, rotation, mirror, width, height, depth, state, source, placedBy, createdAt,
                regenAt, blocks, regionId);
    }
}
