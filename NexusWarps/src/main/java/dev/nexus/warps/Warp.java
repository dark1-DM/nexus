package dev.nexus.warps;

import dev.nexus.core.util.StoredLocation;
import org.bukkit.Material;

import java.util.Locale;
import java.util.UUID;

/**
 * A warp. Server warps have no owner; player warps belong to a player and can be public or private.
 *
 * @param permission extra permission needed to use a server warp (null = none)
 * @param category   id of the warp's category (config.yml {@code categories})
 * @param cost       price of one visit (0 = free); paid to the owner for player warps
 */
public record Warp(String name, UUID owner, String ownerName, StoredLocation location, Material icon,
                   String description, boolean isPublic, String permission, long visits, long createdAt,
                   String category, double cost) {

    public String key() {
        return key(name);
    }

    public static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    public boolean isServerWarp() {
        return owner == null;
    }

    public boolean isOwnedBy(UUID uuid) {
        return owner != null && owner.equals(uuid);
    }

    public Warp withName(String v) {
        return new Warp(v, owner, ownerName, location, icon, description, isPublic, permission, visits, createdAt, category, cost);
    }

    public Warp withLocation(StoredLocation v) {
        return new Warp(name, owner, ownerName, v, icon, description, isPublic, permission, visits, createdAt, category, cost);
    }

    public Warp withIcon(Material v) {
        return new Warp(name, owner, ownerName, location, v, description, isPublic, permission, visits, createdAt, category, cost);
    }

    public Warp withDescription(String v) {
        return new Warp(name, owner, ownerName, location, icon, v, isPublic, permission, visits, createdAt, category, cost);
    }

    public Warp withPublic(boolean v) {
        return new Warp(name, owner, ownerName, location, icon, description, v, permission, visits, createdAt, category, cost);
    }

    public Warp withPermission(String v) {
        return new Warp(name, owner, ownerName, location, icon, description, isPublic, v, visits, createdAt, category, cost);
    }

    public Warp withCategory(String v) {
        return new Warp(name, owner, ownerName, location, icon, description, isPublic, permission, visits, createdAt, v, cost);
    }

    public Warp withCost(double v) {
        return new Warp(name, owner, ownerName, location, icon, description, isPublic, permission, visits, createdAt, category, v);
    }

    public Warp withVisits(long v) {
        return new Warp(name, owner, ownerName, location, icon, description, isPublic, permission, v, createdAt, category, cost);
    }
}
