package dev.nexus.items;

import org.bukkit.Material;

/** A category from config.yml, used to group items in the browser. */
public record ItemCategory(String id, String name, Material icon, int order) {
}
