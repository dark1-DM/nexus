package dev.nexus.core.util;

import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;

import java.util.List;
import java.util.logging.Logger;

/**
 * A place in one world: a sphere ({@code x y z radius}) or a box ({@code from: [x, y, z]} to {@code to: [x, y, z]},
 * both corners included). Used by quest VISIT objectives and combat safe zones.
 */
public record Area(String world, double x, double y, double z, double radius, double[] min, double[] max) {

    public static Area sphere(String world, double x, double y, double z, double radius) {
        return new Area(world, x, y, z, radius, null, null);
    }

    public static Area box(String world, double x1, double y1, double z1, double x2, double y2, double z2) {
        return new Area(world, 0, 0, 0, 0, new double[]{Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2)},
                new double[]{Math.max(x1, x2) + 1, Math.max(y1, y2) + 1, Math.max(z1, z2) + 1});
    }

    public boolean isBox() {
        return min != null;
    }

    public boolean contains(Location l) {
        if (l == null || l.getWorld() == null || !l.getWorld().getName().equalsIgnoreCase(world)) {
            return false;
        }
        if (isBox()) {
            return l.getX() >= min[0] && l.getX() < max[0] && l.getY() >= min[1] && l.getY() < max[1]
                    && l.getZ() >= min[2] && l.getZ() < max[2];
        }
        double dx = l.getX() - x;
        double dy = l.getY() - y;
        double dz = l.getZ() - z;
        return dx * dx + dy * dy + dz * dz <= radius * radius;
    }

    /**
     * Reads {@code {world, x, y, z, radius}} or {@code {world, from: [x, y, z], to: [x, y, z]}}. Logs a warning and
     * returns null when the section is incomplete.
     */
    public static Area parse(ConfigurationSection s, double defaultRadius, Logger log, String where) {
        if (s == null || s.getString("world", "").isBlank()) {
            if (log != null) {
                log.warning(where + ": needs a world (world, x, y, z, radius or world, from, to); skipped.");
            }
            return null;
        }
        String world = s.getString("world");
        if (s.isList("from") || s.isList("to")) {
            List<Double> a = s.getDoubleList("from");
            List<Double> b = s.getDoubleList("to");
            if (a.size() != 3 || b.size() != 3) {
                if (log != null) {
                    log.warning(where + ": 'from' and 'to' need three numbers each, like [10, 60, -20]; skipped.");
                }
                return null;
            }
            return box(world, a.get(0), a.get(1), a.get(2), b.get(0), b.get(1), b.get(2));
        }
        return sphere(world, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"), Math.max(0.5, s.getDouble("radius", defaultRadius)));
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Area a && world.equalsIgnoreCase(a.world) && x == a.x && y == a.y && z == a.z && radius == a.radius
                && java.util.Arrays.equals(min, a.min) && java.util.Arrays.equals(max, a.max);
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(world.toLowerCase(java.util.Locale.ROOT), x, y, z, radius,
                java.util.Arrays.hashCode(min), java.util.Arrays.hashCode(max));
    }

    @Override
    public String toString() {
        return isBox() ? world + " " + (int) min[0] + "," + (int) min[1] + "," + (int) min[2] + " to " + (int) (max[0] - 1) + ","
                + (int) (max[1] - 1) + "," + (int) (max[2] - 1) : world + " " + x + "," + y + "," + z + " r" + radius;
    }
}
