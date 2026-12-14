package dev.nexus.structures;

import org.bukkit.Material;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * The templates written to an empty template folder: a ruin, a camp, a shrine and a crypt room (a connector example for the
 * dungeon engine). They are plain examples: copy or record your own and delete these.
 */
final class SampleTemplates {

    private SampleTemplates() {
    }

    static void writeAll(TemplateLibrary library) throws IOException {
        watchtower(library);
        camp(library);
        shrine(library);
        cryptRoom(library);
    }

    private static TemplateMeta meta(String id, String name, String description, String category, Material icon, double chance, List<String> biomes,
                                     Map<String, Boolean> protect, int regen, List<TemplateMeta.LootPoint> loot, List<TemplateMeta.MobPoint> mobs,
                                     List<TemplateMeta.PoiDef> pois, List<TemplateMeta.Connector> connectors, int offset, String greeting) {
        TemplateMeta.Natural natural = new TemplateMeta.Natural(chance > 0, chance, 1, biomes, List.of(), 120, 0, 350, 5);
        return new TemplateMeta(name, description, category, icon, true, offset, natural, protect, greeting, "", regen, loot, mobs, pois, connectors);
    }

    private static void watchtower(TemplateLibrary lib) throws IOException {
        Template.Builder b = new Template.Builder(7, 9, 7);
        b.fill(0, 0, 0, 6, 0, 6, "minecraft:stone_bricks");
        for (int y = 1; y <= 6; y++) {
            int top = y <= 3 ? 6 : 7 - y; // the walls get lower towards one side: a ruin
            for (int i = 0; i <= 6; i++) {
                if (i + y * 3 % 5 > top + 2) {
                    continue;
                }
                String block = (i + y) % 3 == 0 ? "minecraft:mossy_stone_bricks" : (i * y) % 4 == 0 ? "minecraft:cracked_stone_bricks" : "minecraft:stone_bricks";
                b.set(i, y, 0, block).set(i, y, 6, block).set(0, y, i, block).set(6, y, i, block);
            }
        }
        b.set(3, 1, 0, "minecraft:air").set(3, 2, 0, "minecraft:air");
        b.set(1, 1, 5, "minecraft:chest[facing=north]");
        b.set(5, 1, 1, "minecraft:barrel[facing=up]");
        b.set(3, 1, 3, "minecraft:campfire[lit=false]");
        b.set(1, 1, 1, "minecraft:cobweb").set(5, 4, 5, "minecraft:cobweb");
        b.set(2, 1, 3, "minecraft:stone_brick_stairs[facing=east,half=bottom]");
        lib.save("ruined_watchtower", b.build(), meta("ruined_watchtower", "Ruined Watchtower", "A collapsed lookout with a chest in the corner.", "ruin",
                Material.MOSSY_STONE_BRICKS, 0.004, List.of(), Map.of(), 0,
                List.of(new TemplateMeta.LootPoint(1, 1, 5, "structures-common"), new TemplateMeta.LootPoint(5, 1, 1, "structures-common")),
                List.of(new TemplateMeta.MobPoint(3, 1, 4, "crypt_ghoul")), List.of(), List.of(), -1, ""));
    }

    private static void camp(TemplateLibrary lib) throws IOException {
        Template.Builder b = new Template.Builder(9, 4, 9);
        b.fill(0, 0, 0, 8, 0, 8, "minecraft:coarse_dirt");
        b.set(4, 1, 4, "minecraft:campfire[lit=true]");
        for (int[] p : new int[][]{{3, 4}, {5, 4}, {4, 3}, {4, 5}}) {
            b.set(p[0], 1, p[1], "minecraft:hay_block[axis=x]");
        }
        b.set(4, 1, 4, "minecraft:campfire[lit=true]");
        // a small tent of white wool on the west side
        b.fill(0, 1, 1, 0, 1, 3, "minecraft:white_wool").fill(2, 1, 1, 2, 1, 3, "minecraft:white_wool").fill(0, 2, 1, 2, 2, 1, "minecraft:white_wool");
        b.fill(0, 2, 3, 2, 2, 3, "minecraft:white_wool").fill(1, 2, 2, 1, 2, 2, "minecraft:white_wool").fill(1, 1, 2, 1, 1, 2, "minecraft:air");
        b.set(1, 1, 2, "minecraft:red_bed[facing=south,part=foot]").set(1, 1, 3, "minecraft:red_bed[facing=south,part=head]");
        b.set(7, 1, 7, "minecraft:barrel[facing=up]").set(7, 1, 6, "minecraft:oak_fence").set(7, 2, 6, "minecraft:lantern[hanging=false]");
        b.set(6, 1, 1, "minecraft:chest[facing=west]");
        lib.save("wanderer_camp", b.build(), meta("wanderer_camp", "Wanderer's Camp", "An abandoned camp with a fire pit and a few supplies.", "camp",
                Material.CAMPFIRE, 0.004, List.of("plains", "forest", "meadow", "savanna", "taiga"), Map.of(), 0,
                List.of(new TemplateMeta.LootPoint(7, 1, 7, "structures-common"), new TemplateMeta.LootPoint(6, 1, 1, "structures-common")),
                List.of(), List.of(), List.of(), -1, ""));
    }

    private static void shrine(TemplateLibrary lib) throws IOException {
        Template.Builder b = new Template.Builder(9, 7, 9);
        b.fill(0, 0, 0, 8, 0, 8, "minecraft:stone_bricks").fill(1, 1, 1, 7, 1, 7, "minecraft:polished_andesite");
        b.fill(2, 2, 2, 6, 2, 6, "minecraft:chiseled_stone_bricks");
        for (int[] p : new int[][]{{2, 2}, {6, 2}, {2, 6}, {6, 6}}) {
            b.fill(p[0], 3, p[1], p[0], 5, p[1], "minecraft:stone_brick_wall");
            b.set(p[0], 6, p[1], "minecraft:lantern[hanging=false]");
        }
        b.set(4, 3, 4, "minecraft:enchanting_table").set(4, 3, 6, "minecraft:chest[facing=north]");
        b.set(4, 1, 0, "minecraft:stone_brick_stairs[facing=south,half=bottom]").set(3, 1, 0, "minecraft:stone_brick_stairs[facing=south,half=bottom]")
                .set(5, 1, 0, "minecraft:stone_brick_stairs[facing=south,half=bottom]");
        lib.save("old_shrine", b.build(), meta("old_shrine", "Old Shrine", "A weathered shrine. The area around it is protected.", "shrine",
                Material.ENCHANTING_TABLE, 0.0025, List.of("plains", "forest", "taiga", "meadow", "birch_forest", "dark_forest"),
                Map.of("build", false, "break", false, "explosions", false, "fire", false), 60,
                List.of(new TemplateMeta.LootPoint(4, 3, 6, "structures-shrine")), List.of(),
                List.of(new TemplateMeta.PoiDef("altar", "Shrine altar", 4, 3, 4, 5, false)), List.of(), -1, "<#9B7BFF>An old shrine"));
    }

    private static void cryptRoom(TemplateLibrary lib) throws IOException {
        Template.Builder b = new Template.Builder(9, 5, 9);
        b.fill(0, 0, 0, 8, 0, 8, "minecraft:deepslate_tiles").fill(0, 4, 0, 8, 4, 8, "minecraft:deepslate_bricks");
        b.fill(0, 1, 0, 8, 3, 0, "minecraft:deepslate_bricks").fill(0, 1, 8, 8, 3, 8, "minecraft:deepslate_bricks")
                .fill(0, 1, 0, 0, 3, 8, "minecraft:deepslate_bricks").fill(8, 1, 0, 8, 3, 8, "minecraft:deepslate_bricks");
        b.fill(1, 1, 1, 7, 3, 7, "minecraft:air");
        b.fill(4, 1, 0, 4, 2, 0, "minecraft:air").fill(4, 1, 8, 4, 2, 8, "minecraft:air");
        b.set(2, 1, 2, "minecraft:chest[facing=south]").set(6, 3, 6, "minecraft:lantern[hanging=true]").set(2, 3, 6, "minecraft:lantern[hanging=true]");
        lib.save("crypt_room", b.build(), meta("crypt_room", "Crypt Room", "A room with a door on its north and south wall. Not placed in the world by itself.", "room",
                Material.DEEPSLATE_BRICKS, 0, List.of(), Map.of(), 0, List.of(new TemplateMeta.LootPoint(2, 1, 2, "structures-common")),
                List.of(), List.of(), List.of(new TemplateMeta.Connector(4, 1, 0, "north"), new TemplateMeta.Connector(4, 1, 8, "south")), 0, ""));
    }
}
