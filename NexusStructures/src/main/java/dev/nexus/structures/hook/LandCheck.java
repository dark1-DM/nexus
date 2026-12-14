package dev.nexus.structures.hook;

import org.bukkit.World;

/** Tells whether player land (NexusClaims) lies inside a block area. */
public interface LandCheck {

    /** A description of the first claim found in the chunk range, or null when the land is free. */
    String claimIn(World world, int minChunkX, int minChunkZ, int maxChunkX, int maxChunkZ);
}
