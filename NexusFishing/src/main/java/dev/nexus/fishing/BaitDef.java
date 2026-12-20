package dev.nexus.fishing;

import org.bukkit.Material;

/** Bait kept in the off hand. It is used up when it was on the line for a catch. */
public record BaitDef(String id, String name, Material item, double luck, String description) {
}
