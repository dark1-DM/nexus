package dev.nexus.hub.catalog;

import org.bukkit.Material;

/** A group of plugins shown as one button on the main menu. */
public record Category(String id, Material icon, String name, String description) {
}
