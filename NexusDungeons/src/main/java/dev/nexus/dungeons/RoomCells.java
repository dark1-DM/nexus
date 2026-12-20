package dev.nexus.dungeons;

import dev.nexus.structures.Template;

import java.util.ArrayList;
import java.util.List;

/** Finds the floor cells of a template where a mob, a switch or a chest can go. */
final class RoomCells {

    private RoomCells() {
    }

    /** A cell in template coordinates ({@code y} is the level of the feet). */
    record Cell(int x, int y, int z) {
    }

    static boolean open(String state) {
        return state == null || state.equals(Template.SKIP) || state.startsWith("minecraft:air") || state.startsWith("minecraft:cave_air")
                || state.startsWith("minecraft:void_air");
    }

    private static boolean floor(String state) {
        return !open(state) && !state.contains("water") && !state.contains("lava") && !state.contains("carpet") && !state.contains("cobweb")
                && !state.contains("fire") && !state.contains("door") && !state.contains("bars") && !state.contains("torch") && !state.contains("button")
                && !state.contains("lever") && !state.contains("slab[type=top") && !state.contains("trapdoor");
    }

    /**
     * Cells with a solid floor and two open blocks above, at least {@code clearance} blocks away from every doorway (so a mob or a
     * chest never blocks a door), in a fixed order (x, then z, then y).
     */
    static List<Cell> spawnCells(Template t, List<int[]> doorways, int clearance) {
        List<Cell> out = new ArrayList<>();
        for (int x = 1; x < t.sizeX() - 1; x++) {
            for (int z = 1; z < t.sizeZ() - 1; z++) {
                for (int y = 1; y < t.sizeY() - 2; y++) {
                    if (floor(t.stateAt(x, y - 1, z)) && open(t.stateAt(x, y, z)) && open(t.stateAt(x, y + 1, z)) && open(t.stateAt(x, y + 2, z))
                            && clearOfDoors(x, y, z, doorways, clearance)) {
                        out.add(new Cell(x, y, z));
                        break;
                    }
                }
            }
        }
        return out;
    }

    private static boolean clearOfDoors(int x, int y, int z, List<int[]> doorways, int clearance) {
        for (int[] d : doorways) {
            int dx = x - d[0];
            int dz = z - d[2];
            if (dx * dx + dz * dz <= clearance * clearance && Math.abs(y - d[1]) <= 3) {
                return false;
            }
        }
        return true;
    }
}
