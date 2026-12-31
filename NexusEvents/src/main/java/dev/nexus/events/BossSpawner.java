package dev.nexus.events;

import org.bukkit.Location;

import java.util.UUID;

/**
 * What a boss invasion needs. NexusBosses registers one in Bukkit's ServicesManager; NexusEvents cannot depend on
 * NexusBosses because NexusBosses already depends on it. Main thread only.
 */
public interface BossSpawner {

    /** Spawns a boss that belongs to {@code instance}; the entity's id, or null when it could not be spawned. */
    UUID spawn(String bossId, Location at, String instance);

    /** Takes away that boss if it is still alive, without a kill or rewards of its own. */
    void remove(String bossId, String instance);
}
