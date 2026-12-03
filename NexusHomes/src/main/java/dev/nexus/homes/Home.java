package dev.nexus.homes;

import dev.nexus.core.util.StoredLocation;
import org.bukkit.Material;

import java.util.Locale;
import java.util.UUID;

/**
 * A player's home. Names are unique per player, ignoring case.
 */
public record Home(UUID owner, String name, StoredLocation location, Material icon, long createdAt) {

    public String key() {
        return key(name);
    }

    public static String key(String name) {
        return name.toLowerCase(Locale.ROOT);
    }

    public Home withName(String newName) {
        return new Home(owner, newName, location, icon, createdAt);
    }

    public Home withIcon(Material newIcon) {
        return new Home(owner, name, location, newIcon, createdAt);
    }

    public Home withLocation(StoredLocation newLocation) {
        return new Home(owner, name, newLocation, icon, createdAt);
    }
}
