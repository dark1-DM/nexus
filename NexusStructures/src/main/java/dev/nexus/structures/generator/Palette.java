package dev.nexus.structures.generator;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The blocks a generator builds with. Every field is a block data string without block states that the generator sets itself
 * (stairs and doors get their facing from the generator).
 *
 * @param wall        the wall blocks
 * @param pillar      corner posts and pilasters
 * @param trim        beams between floors and the cap of walls
 * @param floor       floors
 * @param floorStairs the stair block of the inside staircase
 * @param foundation  the ground course
 * @param roofStairs  roof slope
 * @param roofBlock   roof ridge, flat roofs and parapets
 * @param door        the front door
 */
public record Palette(String name, String wall, String pillar, String trim, String floor, String floorStairs, String foundation,
                      String roofStairs, String roofBlock, String door) {

    public static final String LIGHT = "minecraft:lantern[hanging=true]";
    public static final String AIR = "minecraft:air";

    private static final Map<String, Palette> PRESETS = new LinkedHashMap<>();

    static {
        add(new Palette("oak", "minecraft:oak_planks", "minecraft:oak_log", "minecraft:stripped_oak_log", "minecraft:spruce_planks",
                "minecraft:spruce_stairs", "minecraft:cobblestone", "minecraft:dark_oak_stairs", "minecraft:dark_oak_planks", "minecraft:oak_door"));
        add(new Palette("spruce", "minecraft:spruce_planks", "minecraft:spruce_log", "minecraft:stripped_spruce_log", "minecraft:dark_oak_planks",
                "minecraft:dark_oak_stairs", "minecraft:stone_bricks", "minecraft:spruce_stairs", "minecraft:spruce_planks", "minecraft:spruce_door"));
        add(new Palette("birch", "minecraft:birch_planks", "minecraft:stripped_birch_log", "minecraft:birch_log", "minecraft:oak_planks",
                "minecraft:oak_stairs", "minecraft:stone", "minecraft:birch_stairs", "minecraft:birch_planks", "minecraft:birch_door"));
        add(new Palette("stone", "minecraft:stone_bricks", "minecraft:polished_andesite", "minecraft:smooth_stone", "minecraft:oak_planks",
                "minecraft:oak_stairs", "minecraft:cobblestone", "minecraft:stone_brick_stairs", "minecraft:stone_bricks", "minecraft:oak_door"));
        add(new Palette("brick", "minecraft:bricks", "minecraft:stripped_dark_oak_log", "minecraft:polished_andesite", "minecraft:spruce_planks",
                "minecraft:spruce_stairs", "minecraft:stone_bricks", "minecraft:brick_stairs", "minecraft:bricks", "minecraft:dark_oak_door"));
        add(new Palette("sandstone", "minecraft:smooth_sandstone", "minecraft:cut_sandstone", "minecraft:chiseled_sandstone", "minecraft:birch_planks",
                "minecraft:birch_stairs", "minecraft:sandstone", "minecraft:sandstone_stairs", "minecraft:cut_sandstone", "minecraft:acacia_door"));
        add(new Palette("deepslate", "minecraft:deepslate_bricks", "minecraft:polished_deepslate", "minecraft:chiseled_deepslate",
                "minecraft:dark_oak_planks", "minecraft:dark_oak_stairs", "minecraft:cobbled_deepslate", "minecraft:deepslate_tile_stairs",
                "minecraft:deepslate_tiles", "minecraft:dark_oak_door"));
        add(new Palette("cherry", "minecraft:cherry_planks", "minecraft:cherry_log", "minecraft:stripped_cherry_log", "minecraft:birch_planks",
                "minecraft:birch_stairs", "minecraft:stone_bricks", "minecraft:cherry_stairs", "minecraft:cherry_planks", "minecraft:cherry_door"));
    }

    private static void add(Palette p) {
        PRESETS.put(p.name(), p);
    }

    public static Map<String, Palette> presets() {
        return Map.copyOf(PRESETS);
    }

    public static java.util.List<String> names() {
        return java.util.List.copyOf(PRESETS.keySet());
    }

    public static Palette named(String name) {
        return PRESETS.get(name);
    }

    public String stairs(String base, String facing, String half) {
        return base + "[facing=" + facing + ",half=" + half + ",shape=straight]";
    }

    public String doorState(String facing, boolean upper) {
        return door + "[facing=" + facing + ",half=" + (upper ? "upper" : "lower") + ",hinge=left,open=false,powered=false]";
    }

    /** A glass pane that joins its neighbours along the wall: {@code alongX} for a wall that runs west to east. */
    public static String pane(boolean alongX) {
        return alongX ? "minecraft:glass_pane[east=true,west=true]" : "minecraft:glass_pane[north=true,south=true]";
    }
}
