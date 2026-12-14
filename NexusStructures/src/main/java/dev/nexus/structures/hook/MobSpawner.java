package dev.nexus.structures.hook;

import org.bukkit.Location;

/** Spawns mobs through NexusMobs; absent when NexusMobs is not installed. */
public interface MobSpawner {

    boolean has(String mobId);

    /** Spawns the mob unless {@code ownerKey} already has one alive; true when a mob is there afterwards. */
    boolean ensure(String mobId, Location at, String ownerKey);

    /** Removes the mobs spawned for the given owner keys (used by undo). */
    int removeOwned(String ownerPrefix);
}
