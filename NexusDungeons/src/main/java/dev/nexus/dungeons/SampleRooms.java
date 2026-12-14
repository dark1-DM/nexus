package dev.nexus.dungeons;

import dev.nexus.structures.Template;
import dev.nexus.structures.TemplateLibrary;
import dev.nexus.structures.TemplateMeta;
import org.bukkit.Material;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** The rooms of the sample dungeon. Each is written only when no template with that id exists, so edited rooms are never replaced. */
final class SampleRooms {

    private SampleRooms() {
    }

    static void writeMissing(TemplateLibrary lib) throws IOException {
        if (lib.get("dungeon_entrance") == null) {
            entrance(lib);
        }
        if (lib.get("dungeon_chamber") == null) {
            chamber(lib);
        }
        if (lib.get("dungeon_hall") == null) {
            hall(lib);
        }
        if (lib.get("dungeon_boss") == null) {
            boss(lib);
        }
    }

    private static TemplateMeta meta(String name, String description, Material icon, List<TemplateMeta.Connector> connectors) {
        TemplateMeta.Natural never = new TemplateMeta.Natural(false, 0, 1, List.of(), List.of(), 120, 0, 350, 5);
        return new TemplateMeta(name, description, "dungeon", icon, true, 0, never, Map.of(), "", "", 0, List.of(), List.of(), List.of(), connectors);
    }

    private static Template.Builder shell(int w, int h, int d) {
        Template.Builder b = new Template.Builder(w, h, d);
        b.fill(0, 0, 0, w - 1, 0, d - 1, "minecraft:deepslate_tiles").fill(0, h - 1, 0, w - 1, h - 1, d - 1, "minecraft:deepslate_bricks");
        b.fill(0, 1, 0, w - 1, h - 2, 0, "minecraft:deepslate_bricks").fill(0, 1, d - 1, w - 1, h - 2, d - 1, "minecraft:deepslate_bricks");
        b.fill(0, 1, 0, 0, h - 2, d - 1, "minecraft:deepslate_bricks").fill(w - 1, 1, 0, w - 1, h - 2, d - 1, "minecraft:deepslate_bricks");
        b.fill(1, 1, 1, w - 2, h - 2, d - 2, "minecraft:air");
        return b;
    }

    private static void entrance(TemplateLibrary lib) throws IOException {
        Template.Builder b = shell(9, 5, 9);
        b.fill(4, 1, 8, 4, 2, 8, "minecraft:air");
        b.set(1, 3, 1, "minecraft:lantern[hanging=true]").set(7, 3, 1, "minecraft:lantern[hanging=true]");
        b.fill(3, 1, 3, 5, 1, 5, "minecraft:polished_deepslate");
        lib.save("dungeon_entrance", b.build(), meta("Dungeon Entrance", "Where a run starts. One doorway on the south wall.", Material.DEEPSLATE_TILES,
                List.of(new TemplateMeta.Connector(4, 1, 8, "south"))));
    }

    private static void chamber(TemplateLibrary lib) throws IOException {
        Template.Builder b = shell(9, 5, 9);
        b.fill(4, 1, 0, 4, 2, 0, "minecraft:air").fill(4, 1, 8, 4, 2, 8, "minecraft:air");
        b.set(1, 3, 1, "minecraft:lantern[hanging=true]").set(7, 3, 7, "minecraft:lantern[hanging=true]");
        b.fill(1, 1, 1, 1, 2, 1, "minecraft:deepslate_brick_wall").fill(7, 1, 7, 7, 2, 7, "minecraft:deepslate_brick_wall");
        lib.save("dungeon_chamber", b.build(), meta("Dungeon Chamber", "A plain chamber with a doorway on its north and south wall.", Material.DEEPSLATE_BRICKS,
                List.of(new TemplateMeta.Connector(4, 1, 0, "north"), new TemplateMeta.Connector(4, 1, 8, "south"))));
    }

    private static void hall(TemplateLibrary lib) throws IOException {
        Template.Builder b = shell(11, 5, 11);
        for (int[] c : new int[][]{{5, 0}, {5, 10}}) {
            b.fill(c[0], 1, c[1], c[0], 2, c[1], "minecraft:air");
        }
        b.fill(0, 1, 5, 0, 2, 5, "minecraft:air").fill(10, 1, 5, 10, 2, 5, "minecraft:air");
        for (int[] p : new int[][]{{3, 3}, {7, 3}, {3, 7}, {7, 7}}) {
            b.fill(p[0], 1, p[1], p[0], 3, p[1], "minecraft:deepslate_brick_wall");
        }
        b.set(5, 3, 5, "minecraft:lantern[hanging=true]");
        lib.save("dungeon_hall", b.build(), meta("Dungeon Hall", "A hall with a doorway on every wall.", Material.DEEPSLATE_BRICKS,
                List.of(new TemplateMeta.Connector(5, 1, 0, "north"), new TemplateMeta.Connector(5, 1, 10, "south"),
                        new TemplateMeta.Connector(0, 1, 5, "west"), new TemplateMeta.Connector(10, 1, 5, "east"))));
    }

    private static void boss(TemplateLibrary lib) throws IOException {
        Template.Builder b = shell(17, 8, 17);
        b.fill(1, 1, 1, 15, 6, 15, "minecraft:air");
        b.fill(8, 1, 0, 8, 2, 0, "minecraft:air");
        b.fill(6, 1, 6, 10, 1, 10, "minecraft:chiseled_deepslate");
        for (int[] p : new int[][]{{3, 3}, {13, 3}, {3, 13}, {13, 13}}) {
            b.fill(p[0], 1, p[1], p[0], 5, p[1], "minecraft:polished_deepslate");
            b.set(p[0], 6, p[1], "minecraft:lantern[hanging=true]");
        }
        lib.save("dungeon_boss", b.build(), meta("Dungeon Boss Room", "The last room. One doorway on the north wall.", Material.CHISELED_DEEPSLATE,
                List.of(new TemplateMeta.Connector(8, 1, 0, "north"))));
    }
}
