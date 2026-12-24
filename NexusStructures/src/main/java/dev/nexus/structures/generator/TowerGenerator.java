package dev.nexus.structures.generator;

import dev.nexus.structures.Template;
import org.bukkit.Material;

import java.util.List;

/**
 * A square tower with a door in the north wall, a floor about every six blocks, one ladder from the ground to the roof, window slits,
 * lanterns under every floor and a battlement on top.
 */
public final class TowerGenerator implements BuildingGenerator {

    static final int FLOOR_GAP = 6;

    @Override
    public String id() {
        return "tower";
    }

    @Override
    public String name() {
        return "Tower";
    }

    @Override
    public String description() {
        return "A tower with floors, a ladder, window slits and a battlement.";
    }

    @Override
    public Material icon() {
        return Material.STONE_BRICK_WALL;
    }

    @Override
    public List<Spec> specs() {
        return List.of(
                Spec.number("size", "Width", Material.STONE_BRICKS, 5, 15, 2, 7),
                Spec.number("height", "Height", Material.LADDER, 8, 64, 2, 18));
    }

    @Override
    public int[] size(Params p) {
        return new int[]{p.number("size"), p.number("height") + 3, p.number("size")};
    }

    @Override
    public String title(Params p) {
        return "Tower " + p.number("size") + "x" + p.number("size") + ", " + p.number("height") + " high";
    }

    @Override
    public Template build(Params p, Palette pal) {
        int s = p.number("size");
        int h = p.number("height");
        int[] size = size(p);
        Template.Builder b = new Template.Builder(size[0], size[1], size[2]);
        int c = s / 2;

        b.fill(0, 0, 0, s - 1, 0, s - 1, pal.foundation());
        b.fill(1, 0, 1, s - 2, 0, s - 2, pal.floor());
        b.fill(1, 1, 1, s - 2, h, s - 2, Palette.AIR);
        b.fill(0, 1, 0, s - 1, h, 0, pal.wall());
        b.fill(0, 1, s - 1, s - 1, h, s - 1, pal.wall());
        b.fill(0, 1, 0, 0, h, s - 1, pal.wall());
        b.fill(s - 1, 1, 0, s - 1, h, s - 1, pal.wall());
        for (int[] corner : new int[][]{{0, 0}, {s - 1, 0}, {0, s - 1}, {s - 1, s - 1}}) {
            b.fill(corner[0], 1, corner[1], corner[0], h, corner[1], pal.pillar());
        }
        // floors every FLOOR_GAP blocks, as long as at least four blocks stay between a floor and the roof platform; the platform is at h
        List<Integer> levels = new java.util.ArrayList<>();
        for (int y = FLOOR_GAP; y <= h - 4; y += FLOOR_GAP) {
            levels.add(y);
        }
        levels.add(h);
        for (int y : levels) {
            ring(b, y, s, pal.trim());
            b.fill(1, y, 1, s - 2, y, s - 2, pal.floor());
            b.set(c, y, s - 2, Palette.AIR);
            b.set(1, y - 1, 1, Palette.LIGHT);
        }
        // ladder against the back wall, up to the roof
        b.fill(c, 1, s - 2, c, h + 1, s - 2, "minecraft:ladder[facing=north]");
        // door and window slits (the back wall stays closed behind the ladder)
        b.set(c, 1, 0, pal.doorState("south", false)).set(c, 2, 0, pal.doorState("south", true));
        for (int y = FLOOR_GAP + 3; y < h - 1; y += FLOOR_GAP) {
            b.set(c, y, 0, Palette.pane(true));
            b.set(0, y, c, Palette.pane(false)).set(s - 1, y, c, Palette.pane(false));
        }
        if (h > 5) {
            b.set(0, 3, c, Palette.pane(false)).set(s - 1, 3, c, Palette.pane(false));
        }
        // battlement: every other cell of the ring, corners two high, and a solid block behind the top ladder rung
        for (int i = 0; i < s; i++) {
            for (int[] e : new int[][]{{i, 0}, {i, s - 1}, {0, i}, {s - 1, i}}) {
                if ((e[0] + e[1]) % 2 == 0) {
                    b.set(e[0], h + 1, e[1], pal.wall());
                }
            }
        }
        b.set(c, h + 1, s - 1, pal.wall());
        for (int[] corner : new int[][]{{0, 0}, {s - 1, 0}, {0, s - 1}, {s - 1, s - 1}}) {
            b.fill(corner[0], h + 1, corner[1], corner[0], h + 2, corner[1], pal.pillar());
        }
        return b.build();
    }

    private static void ring(Template.Builder b, int y, int s, String block) {
        b.fill(0, y, 0, s - 1, y, 0, block);
        b.fill(0, y, s - 1, s - 1, y, s - 1, block);
        b.fill(0, y, 0, 0, y, s - 1, block);
        b.fill(s - 1, y, 0, s - 1, y, s - 1, block);
    }
}
