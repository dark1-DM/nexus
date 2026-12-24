package dev.nexus.structures.generator;

import dev.nexus.structures.Template;
import org.bukkit.Material;

import java.util.List;

/**
 * A house of one to four floors with a front door in the north wall (template z = 0), windows, a lantern on every floor, an
 * inside staircase and a gable or flat roof. Walls are 4 blocks per floor: three blocks of room and one block of ceiling.
 */
public final class HouseGenerator implements BuildingGenerator {

    static final int FLOOR_HEIGHT = 4;

    @Override
    public String id() {
        return "house";
    }

    @Override
    public String name() {
        return "House";
    }

    @Override
    public String description() {
        return "A house with a door, windows, lanterns, an inside staircase and a roof.";
    }

    @Override
    public Material icon() {
        return Material.OAK_DOOR;
    }

    @Override
    public List<Spec> specs() {
        return List.of(
                Spec.number("width", "Width", Material.OAK_PLANKS, 7, 21, 2, 9),
                Spec.number("depth", "Depth", Material.SPRUCE_PLANKS, 5, 21, 2, 7),
                Spec.number("floors", "Floors", Material.LADDER, 1, 4, 1, 1),
                Spec.choice("roof", "Roof", Material.DARK_OAK_STAIRS, "gable", List.of("gable", "flat")));
    }

    @Override
    public int[] size(Params p) {
        int w = p.number("width");
        int d = p.number("depth");
        int top = p.number("floors") * FLOOR_HEIGHT;
        int roof = "gable".equals(p.choice("roof")) ? (d + 1) / 2 : 1;
        return new int[]{w, top + 1 + roof, d};
    }

    @Override
    public String title(Params p) {
        int floors = p.number("floors");
        return "House " + p.number("width") + "x" + p.number("depth") + ", " + floors + (floors == 1 ? " floor" : " floors");
    }

    @Override
    public Template build(Params p, Palette pal) {
        int w = p.number("width");
        int d = p.number("depth");
        int floors = p.number("floors");
        int top = floors * FLOOR_HEIGHT;
        int[] size = size(p);
        Template.Builder b = new Template.Builder(size[0], size[1], size[2]);

        b.fill(0, 0, 0, w - 1, 0, d - 1, pal.foundation());
        b.fill(1, 0, 1, w - 2, 0, d - 2, pal.floor());
        int doorX = w / 2;
        for (int f = 0; f < floors; f++) {
            int y0 = f * FLOOR_HEIGHT;
            b.fill(1, y0 + 1, 1, w - 2, y0 + 3, d - 2, Palette.AIR);
            b.fill(0, y0 + 1, 0, w - 1, y0 + 3, 0, pal.wall());
            b.fill(0, y0 + 1, d - 1, w - 1, y0 + 3, d - 1, pal.wall());
            b.fill(0, y0 + 1, 0, 0, y0 + 3, d - 1, pal.wall());
            b.fill(w - 1, y0 + 1, 0, w - 1, y0 + 3, d - 1, pal.wall());
            for (int[] c : new int[][]{{0, 0}, {w - 1, 0}, {0, d - 1}, {w - 1, d - 1}}) {
                b.fill(c[0], y0 + 1, c[1], c[0], y0 + 3, c[1], pal.pillar());
            }
            // the plate above this floor is the ceiling here and the floor of the next one
            b.fill(0, y0 + FLOOR_HEIGHT, 0, w - 1, y0 + FLOOR_HEIGHT, d - 1, pal.floor());
            b.fill(0, y0 + FLOOR_HEIGHT, 0, w - 1, y0 + FLOOR_HEIGHT, 0, pal.trim());
            b.fill(0, y0 + FLOOR_HEIGHT, d - 1, w - 1, y0 + FLOOR_HEIGHT, d - 1, pal.trim());
            b.fill(0, y0 + FLOOR_HEIGHT, 0, 0, y0 + FLOOR_HEIGHT, d - 1, pal.trim());
            b.fill(w - 1, y0 + FLOOR_HEIGHT, 0, w - 1, y0 + FLOOR_HEIGHT, d - 1, pal.trim());

            for (int x = 2; x <= w - 3; x += 2) {
                if (Math.abs(x - doorX) > 1 || f > 0) {
                    b.set(x, y0 + 2, 0, Palette.pane(true));
                }
                b.set(x, y0 + 2, d - 1, Palette.pane(true));
            }
            for (int z = 2; z <= d - 3; z += 2) {
                b.set(0, y0 + 2, z, Palette.pane(false)).set(w - 1, y0 + 2, z, Palette.pane(false));
            }
            b.set(w / 2, y0 + 3, d / 2, Palette.LIGHT);

            if (f < floors - 1) {
                for (int i = 0; i < 4; i++) {
                    b.set(1 + i, y0 + 1 + i, d - 2, pal.stairs(pal.floorStairs(), "east", "bottom"));
                }
                b.set(2, y0 + FLOOR_HEIGHT, d - 2, Palette.AIR).set(3, y0 + FLOOR_HEIGHT, d - 2, Palette.AIR);
            }
        }
        b.set(doorX, 1, 0, pal.doorState("south", false)).set(doorX, 2, 0, pal.doorState("south", true));

        if ("gable".equals(p.choice("roof"))) {
            int layers = (d + 1) / 2;
            for (int k = 0; k < layers; k++) {
                int y = top + 1 + k;
                int near = k;
                int far = d - 1 - k;
                if (near == far) {
                    b.fill(0, y, near, w - 1, y, near, pal.roofBlock());
                } else {
                    b.fill(0, y, near, w - 1, y, near, pal.stairs(pal.roofStairs(), "south", "bottom"));
                    b.fill(0, y, far, w - 1, y, far, pal.stairs(pal.roofStairs(), "north", "bottom"));
                    if (far - near > 1) {
                        b.fill(0, y, near + 1, 0, y, far - 1, pal.wall());
                        b.fill(w - 1, y, near + 1, w - 1, y, far - 1, pal.wall());
                    }
                }
            }
        } else {
            int y = top + 1;
            b.fill(0, y, 0, w - 1, y, 0, pal.roofBlock());
            b.fill(0, y, d - 1, w - 1, y, d - 1, pal.roofBlock());
            b.fill(0, y, 0, 0, y, d - 1, pal.roofBlock());
            b.fill(w - 1, y, 0, w - 1, y, d - 1, pal.roofBlock());
        }
        return b.build();
    }
}
