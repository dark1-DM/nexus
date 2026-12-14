package dev.nexus.farming;

import org.bukkit.Material;

/** A sprinkler or scarecrow type. Sprinklers add growth speed and water, scarecrows add quality points. */
public record Device(String id, String name, Material block, Kind kind, int radius, double amount) {

    public enum Kind { SPRINKLER, SCARECROW }
}
