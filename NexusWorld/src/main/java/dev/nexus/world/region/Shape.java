package dev.nexus.world.region;

import java.util.List;

/** The area of a region: a box, a polygon extruded between two heights, or a whole world ({@code __global__}). */
public sealed interface Shape permits Shape.Cuboid, Shape.Polygon, Shape.Global {

    boolean contains(int x, int y, int z);

    /** Bounding box on the x/z plane (inclusive block coordinates). */
    int minX();

    int minZ();

    int maxX();

    int maxZ();

    int minY();

    int maxY();

    /** Number of blocks (approximate for polygons). */
    long volume();

    String type();

    /** True when the bounding columns of the two shapes meet (used for overlap checks). */
    default boolean touchesColumns(int x1, int z1, int x2, int z2) {
        return x1 <= maxX() && x2 >= minX() && z1 <= maxZ() && z2 >= minZ();
    }

    record Cuboid(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) implements Shape {

        public static Cuboid of(int x1, int y1, int z1, int x2, int y2, int z2) {
            return new Cuboid(Math.min(x1, x2), Math.min(y1, y2), Math.min(z1, z2),
                    Math.max(x1, x2), Math.max(y1, y2), Math.max(z1, z2));
        }

        @Override
        public boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }

        @Override
        public long volume() {
            return (long) (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        }

        @Override
        public String type() {
            return "cuboid";
        }
    }

    /** A polygon on the x/z plane; points are block columns, the edges include their blocks. */
    record Polygon(List<int[]> points, int minY, int maxY, int minX, int minZ, int maxX, int maxZ) implements Shape {

        public static Polygon of(List<int[]> points, int y1, int y2) {
            if (points.size() < 3) {
                throw new IllegalArgumentException("A polygon needs at least 3 points");
            }
            int minX = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (int[] p : points) {
                minX = Math.min(minX, p[0]);
                maxX = Math.max(maxX, p[0]);
                minZ = Math.min(minZ, p[1]);
                maxZ = Math.max(maxZ, p[1]);
            }
            List<int[]> copy = points.stream().map(p -> new int[]{p[0], p[1]}).toList();
            return new Polygon(copy, Math.min(y1, y2), Math.max(y1, y2), minX, minZ, maxX, maxZ);
        }

        @Override
        public boolean contains(int x, int y, int z) {
            if (y < minY || y > maxY || x < minX || x > maxX || z < minZ || z > maxZ) {
                return false;
            }
            return containsColumn(x, z);
        }

        /** Same rule as WorldGuard's polygons: points on an edge are inside, otherwise even-odd ray casting. */
        boolean containsColumn(int x, int z) {
            int n = points.size();
            boolean inside = false;
            int xOld = points.get(n - 1)[0];
            int zOld = points.get(n - 1)[1];
            for (int[] p : points) {
                int xNew = p[0];
                int zNew = p[1];
                if (xNew == x && zNew == z) {
                    return true;
                }
                int x1;
                int z1;
                int x2;
                int z2;
                if (xNew > xOld) {
                    x1 = xOld;
                    x2 = xNew;
                    z1 = zOld;
                    z2 = zNew;
                } else {
                    x1 = xNew;
                    x2 = xOld;
                    z1 = zNew;
                    z2 = zOld;
                }
                if (x1 <= x && x <= x2) {
                    long cross = (long) (z - z1) * (x2 - x1) - (long) (z2 - z1) * (x - x1);
                    if (cross == 0) {
                        if ((z1 <= z) == (z <= z2)) {
                            return true; // on the edge
                        }
                    } else if (cross < 0 && x1 != x) {
                        inside = !inside;
                    }
                }
                xOld = xNew;
                zOld = zNew;
            }
            return inside;
        }

        @Override
        public long volume() {
            long area2 = 0;
            int n = points.size();
            for (int i = 0; i < n; i++) {
                int[] a = points.get(i);
                int[] b = points.get((i + 1) % n);
                area2 += (long) a[0] * b[1] - (long) b[0] * a[1];
            }
            return Math.max(1, Math.abs(area2) / 2) * (maxY - minY + 1);
        }

        @Override
        public String type() {
            return "polygon";
        }
    }

    /** The whole world: the lowest-priority region, for world-wide defaults. */
    record Global() implements Shape {

        @Override
        public boolean contains(int x, int y, int z) {
            return true;
        }

        @Override
        public int minX() {
            return Integer.MIN_VALUE;
        }

        @Override
        public int minZ() {
            return Integer.MIN_VALUE;
        }

        @Override
        public int maxX() {
            return Integer.MAX_VALUE;
        }

        @Override
        public int maxZ() {
            return Integer.MAX_VALUE;
        }

        @Override
        public int minY() {
            return Integer.MIN_VALUE;
        }

        @Override
        public int maxY() {
            return Integer.MAX_VALUE;
        }

        @Override
        public long volume() {
            return Long.MAX_VALUE;
        }

        @Override
        public String type() {
            return "global";
        }
    }
}
