package dev.nexus.structures.generator;

import dev.nexus.structures.Template;
import org.bukkit.Material;

import java.util.List;

/**
 * A defensive wall running west to east, three blocks thick, with a walkway and merlons on the north (outer) side, a pilaster
 * every eight blocks, a ladder up the inside at both ends and, if asked for, a gate in the middle.
 */
public final class WallGenerator implements BuildingGenerator {

    static final int DEPTH = 5;
    static final int MIN_GATE_HEIGHT = 5;
    static final int MIN_GATE_LENGTH = 10;

    @Override
    public String id() {
        return "wall";
    }

    @Override
    public String name() {
        return "Wall";
    }

    @Override
    public String description() {
        return "A wall with a walkway, merlons, pilasters, ladders at both ends and an optional gate.";
    }

    @Override
    public Material icon() {
        return Material.COBBLESTONE_WALL;
    }

    @Override
    public List<Spec> specs() {
        return List.of(
                Spec.number("length", "Length", Material.STONE_BRICKS, 6, 96, 4, 24),
                Spec.number("height", "Height", Material.LADDER, 3, 12, 1, 6),
                Spec.choice("gate", "Gate", Material.IRON_DOOR, "none", List.of("none", "gate")));
    }

    @Override
    public int[] size(Params p) {
        return new int[]{p.number("length"), p.number("height") + 2, DEPTH};
    }

    @Override
    public String title(Params p) {
        return "Wall " + p.number("length") + " long, " + p.number("height") + " high" + ("gate".equals(p.choice("gate")) ? ", gate" : "");
    }

    @Override
    public void check(Params p) throws GeneratorException {
        boolean gate = "gate".equals(p.choice("gate"));
        if (gate && p.number("height") < MIN_GATE_HEIGHT) {
            throw new GeneratorException("gate-height", String.valueOf(MIN_GATE_HEIGHT));
        }
        if (gate && p.number("length") < MIN_GATE_LENGTH) {
            throw new GeneratorException("gate-length", String.valueOf(MIN_GATE_LENGTH));
        }
    }

    @Override
    public Template build(Params p, Palette pal) {
        int len = p.number("length");
        int h = p.number("height");
        boolean gate = "gate".equals(p.choice("gate"));
        int[] size = size(p);
        Template.Builder b = new Template.Builder(size[0], size[1], size[2]);

        b.fill(0, 0, 1, len - 1, 0, 3, pal.foundation());
        b.fill(0, 1, 1, len - 1, h - 1, 3, pal.wall());
        b.fill(0, h, 1, len - 1, h, 3, pal.trim());
        // merlons on the outer edge of the walkway
        for (int x = 0; x < len; x += 2) {
            b.set(x, h + 1, 1, pal.wall());
        }
        // pilasters on the outside
        for (int x = 0; x < len; x += 8) {
            b.fill(x, 1, 0, x, h, 0, pal.pillar());
            b.set(x, h + 1, 1, pal.pillar());
        }
        b.fill(len - 1, 1, 0, len - 1, h, 0, pal.pillar());
        // ladders on the inside
        for (int x : new int[]{1, len - 2}) {
            b.fill(x, 1, 4, x, h, 4, "minecraft:ladder[facing=south]");
        }
        if (gate) {
            int c = len / 2;
            for (int x = c - 1; x <= c + 1; x++) {
                b.fill(x, 1, 0, x, 3, 4, Palette.AIR);
                b.fill(x, 0, 0, x, 0, 4, pal.floor());
            }
            b.set(c - 2, 4, 2, pal.trim()).set(c + 2, 4, 2, pal.trim());
        }
        return b.build();
    }
}
