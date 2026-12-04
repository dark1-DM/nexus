package dev.nexus.world.select;

import dev.nexus.world.region.Shape;

import java.util.ArrayList;
import java.util.List;

/**
 * A player's wand selection: two corners for a box, or three or more points for a polygon (whose heights come from
 * the corners when set, otherwise the whole world height).
 */
public final class Selection {

    private String world;
    private int[] pos1;
    private int[] pos2;
    private final List<int[]> points = new ArrayList<>();

    public String world() {
        return world;
    }

    private void world(String w) {
        if (world != null && !world.equals(w)) {
            pos1 = null;
            pos2 = null;
            points.clear();
        }
        world = w;
    }

    public void pos1(String w, int x, int y, int z) {
        world(w);
        pos1 = new int[]{x, y, z};
    }

    public void pos2(String w, int x, int y, int z) {
        world(w);
        pos2 = new int[]{x, y, z};
    }

    public int addPoint(String w, int x, int z) {
        world(w);
        points.add(new int[]{x, z});
        return points.size();
    }

    public void clear() {
        pos1 = null;
        pos2 = null;
        points.clear();
    }

    public int[] pos1() {
        return pos1;
    }

    public int[] pos2() {
        return pos2;
    }

    public List<int[]> points() {
        return List.copyOf(points);
    }

    /** The shape, or null when the selection is incomplete. */
    public Shape shape(int worldMinY, int worldMaxY) {
        if (points.size() >= 3) {
            boolean heights = pos1 != null && pos2 != null;
            int y1 = heights ? pos1[1] : worldMinY;
            int y2 = heights ? pos2[1] : worldMaxY;
            return Shape.Polygon.of(points, y1, y2);
        }
        if (pos1 != null && pos2 != null) {
            return Shape.Cuboid.of(pos1[0], pos1[1], pos1[2], pos2[0], pos2[1], pos2[2]);
        }
        return null;
    }
}
