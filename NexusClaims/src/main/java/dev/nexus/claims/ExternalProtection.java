package dev.nexus.claims;

import org.bukkit.World;

/**
 * Another plugin's protected areas (WorldGuard regions, GriefPrevention claims). Players can't claim a chunk that
 * overlaps one, so the two plugins never protect the same land with different rules.
 */
public interface ExternalProtection {

    /** Plugin name, for messages and logs. */
    String name();

    /** Name of the area that overlaps the chunk ({@code "region spawn"}), or null when the chunk is free. */
    String overlap(World world, ChunkPos chunk);
}
