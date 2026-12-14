package dev.nexus.farming;

import org.bukkit.Material;

/** A fertiliser from config: bonuses it adds to one crop. Speed and yield are fractions (0.25 = 25 percent). */
public record Fertiliser(String id, String name, Material item, double speed, int quality, double yield) {
}
