package dev.nexus.structures;

import org.bukkit.Location;
import org.bukkit.World;

/**
 * A point of interest created by a placed structure. {@code key} is {@code structure:<template>} for the structure itself or
 * {@code poi:<template>:<id>} for a marked spot inside it; Exploration discovers by key.
 */
public record Poi(String key, String templateId, String id, long placementId, String name, String world, double x, double y, double z,
                  int radius, boolean hidden) {

    public Location location(World w) {
        return new Location(w, x, y, z);
    }

    public double distanceSquaredXZ(double px, double pz) {
        double dx = px - x;
        double dz = pz - z;
        return dx * dx + dz * dz;
    }
}
