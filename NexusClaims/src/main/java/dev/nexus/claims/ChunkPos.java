package dev.nexus.claims;

import org.bukkit.Chunk;
import org.bukkit.Location;

/** A chunk by world name and chunk coordinates. */
public record ChunkPos(String world, int x, int z) {

    public static ChunkPos of(Location location) {
        return new ChunkPos(location.getWorld().getName(), location.getBlockX() >> 4, location.getBlockZ() >> 4);
    }

    public static ChunkPos of(Chunk chunk) {
        return new ChunkPos(chunk.getWorld().getName(), chunk.getX(), chunk.getZ());
    }

    public ChunkPos offset(int dx, int dz) {
        return new ChunkPos(world, x + dx, z + dz);
    }

    public boolean isNextTo(ChunkPos other) {
        return world.equals(other.world) && Math.abs(x - other.x) + Math.abs(z - other.z) == 1;
    }

    /** Block coordinates of the chunk's centre, for display. */
    public int centerX() {
        return (x << 4) + 8;
    }

    public int centerZ() {
        return (z << 4) + 8;
    }
}
