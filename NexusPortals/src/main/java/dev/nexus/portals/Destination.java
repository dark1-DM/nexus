package dev.nexus.portals;

import dev.nexus.core.util.StoredLocation;

/**
 * Where a portal sends players. {@code LOCATION} uses the stored point, {@code WORLD} goes to the spawn of a world
 * (the NexusSpawn spawn linked to it, else the world's own spawn point), {@code SPAWN} goes to a named NexusSpawn spawn,
 * {@code NONE} only runs the portal's commands.
 */
public record Destination(Type type, String target, StoredLocation location) {

    public enum Type { NONE, LOCATION, WORLD, SPAWN }

    public static final Destination NONE = new Destination(Type.NONE, "", null);

    public static Destination at(StoredLocation location) {
        return new Destination(Type.LOCATION, "", location);
    }

    public static Destination world(String world) {
        return new Destination(Type.WORLD, world, null);
    }

    public static Destination spawn(String name) {
        return new Destination(Type.SPAWN, name, null);
    }

    public String describe() {
        return switch (type) {
            case NONE -> "-";
            case LOCATION -> location.world() + " " + location.coordinates();
            case WORLD -> "world " + target;
            case SPAWN -> "spawn " + target;
        };
    }
}
