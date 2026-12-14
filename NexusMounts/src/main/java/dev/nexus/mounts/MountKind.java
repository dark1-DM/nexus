package dev.nexus.mounts;

import org.bukkit.Material;
import org.bukkit.entity.EntityType;

/** One kind of mount from mounts.yml. Speed is the movement attribute, jump the jump strength, health the maximum. */
public record MountKind(String id, String name, EntityType entity, Material icon, String description, double speed, double jump, double health,
                        double speedPerLevel, double jumpPerLevel, double healthPerLevel, String variant) {

    public double speedAt(int level) {
        return speed + speedPerLevel * level;
    }

    public double jumpAt(int level) {
        return jump + jumpPerLevel * level;
    }

    public double healthAt(int level) {
        return health + healthPerLevel * level;
    }
}
