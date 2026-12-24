package dev.nexus.structures.generator;

import dev.nexus.structures.Template;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/** The generators themselves: sizes, determinism, valid block data, input checks and whether a player can walk through what they make. */
class GeneratorDesignTest {

    private final GeneratorRegistry registry = new GeneratorRegistry();

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private GeneratorRegistry.Design design(String type, String... kv) throws GeneratorException {
        Map<String, String> raw = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            raw.put(kv[i], kv[i + 1]);
        }
        return registry.design(type, raw, 262144);
    }

    @Test
    void everyGeneratorBuildsItsDeclaredSizeAtTheLimitsAndByDefault() throws GeneratorException {
        for (BuildingGenerator g : registry.all()) {
            List<Spec> specs = GeneratorRegistry.specsOf(g);
            for (int variant = 0; variant < 3; variant++) {
                Map<String, String> raw = new LinkedHashMap<>();
                for (Spec s : specs) {
                    if (s.isNumber() && variant == 1) {
                        raw.put(s.key(), String.valueOf(s.min()));
                    } else if (s.isNumber() && variant == 2) {
                        raw.put(s.key(), String.valueOf(s.max()));
                    } else if (!s.isNumber() && variant > 0) {
                        raw.put(s.key(), s.choices().get(s.choices().size() - 1));
                    }
                }
                if (g.id().equals("wall") && variant == 1) {
                    raw.put("gate", "none");
                }
                GeneratorRegistry.Design d = registry.design(g.id(), raw, 262144);
                Template t = registry.build(d);
                assertEquals(d.size()[0], t.sizeX(), g.id() + " " + raw);
                assertEquals(d.size()[1], t.sizeY(), g.id() + " " + raw);
                assertEquals(d.size()[2], t.sizeZ(), g.id() + " " + raw);
                assertTrue(t.solidCount() > 0);
            }
        }
    }

    @Test
    void theSameSettingsGiveTheSameBytesAndTheSameTemplateId() throws Exception {
        GeneratorRegistry.Design a = design("house", "width", "11", "floors", "3");
        GeneratorRegistry.Design b = design("house", "floors", "3", "width", "11", "depth", "7");
        assertEquals(a.templateId(), b.templateId(), "the order of the settings and spelled-out defaults do not matter");
        assertArrayEquals(registry.build(a).encode(), registry.build(b).encode());
        assertNotEquals(a.templateId(), design("house", "width", "11", "floors", "2").templateId());
        assertNotEquals(a.templateId(), design("tower").templateId());
        assertTrue(dev.nexus.structures.TemplateLibrary.ID.matcher(a.templateId()).matches());
    }

    @Test
    void everyBlockOfEveryPaletteIsValidBlockData() throws GeneratorException {
        for (String palette : Palette.names()) {
            for (BuildingGenerator g : registry.all()) {
                Map<String, String> raw = new LinkedHashMap<>();
                raw.put("palette", palette);
                if (g.id().equals("house")) {
                    raw.put("floors", "2");
                }
                if (g.id().equals("wall")) {
                    raw.put("gate", "gate");
                }
                Template t = registry.build(registry.design(g.id(), raw, 262144));
                for (String state : t.palette()) {
                    if (Template.SKIP.equals(state)) {
                        continue;
                    }
                    try {
                        assertNotNull(Bukkit.createBlockData(state));
                    } catch (IllegalArgumentException e) {
                        // MockBukkit does not know every block state of the real game (ladder facing, lantern hanging, pane connections).
                        // For those the block itself is still checked, without the state.
                        assertTrue(e.getMessage().contains("Can not apply block data key"), g.id() + "/" + palette + ": " + state + ": " + e.getMessage());
                        assertNotNull(Bukkit.createBlockData(state.substring(0, state.indexOf('['))), state);
                    }
                }
            }
        }
    }

    @Test
    void badInputIsRefusedWithAReason() {
        assertEquals("unknown-type", code(() -> design("castle")));
        assertEquals("unknown-parameter", code(() -> design("house", "colour", "red")));
        assertEquals("bad-number", code(() -> design("house", "width", "wide")));
        assertEquals("out-of-range", code(() -> design("house", "width", "99")));
        assertEquals("out-of-range", code(() -> design("house", "floors", "0")));
        assertEquals("bad-choice", code(() -> design("house", "roof", "dome")));
        assertEquals("bad-choice", code(() -> design("house", "palette", "gold")));
        assertEquals("gate-height", code(() -> design("wall", "height", "4", "gate", "gate")));
        assertEquals("gate-length", code(() -> design("wall", "length", "8", "gate", "gate")));
        assertEquals("too-big", code(() -> registry.design("tower", Map.of("size", "15", "height", "64"), 5000)));
        assertDoesNotThrow(() -> design("HOUSE", "WIDTH", "9", "Palette", "STONE"), "case does not matter");
    }

    private interface Check {
        void run() throws GeneratorException;
    }

    private static String code(Check c) {
        try {
            c.run();
        } catch (GeneratorException e) {
            return e.code();
        }
        return "none";
    }

    @Test
    void specsStepAndWrap() {
        Spec number = Spec.number("w", "Width", org.bukkit.Material.STONE, 5, 15, 2, 9);
        assertEquals("11", number.shifted("9", 1));
        assertEquals("7", number.shifted("9", -1));
        assertEquals("15", number.shifted("9", 50), "clamped at the top");
        assertEquals("5", number.shifted("9", -50), "clamped at the bottom");
        Spec choice = Spec.choice("r", "Roof", org.bukkit.Material.STONE, "gable", List.of("gable", "flat"));
        assertEquals("flat", choice.shifted("gable", 1));
        assertEquals("gable", choice.shifted("flat", 1), "wraps round");
        assertEquals("flat", choice.shifted("gable", -1));
    }

    @Test
    void houseHasADoorWindowsLanternAndARoof() throws GeneratorException {
        Template t = registry.build(design("house", "width", "9", "depth", "7", "floors", "1", "palette", "oak"));
        assertTrue(t.stateAt(4, 1, 0).startsWith("minecraft:oak_door[facing=south,half=lower"));
        assertTrue(t.stateAt(4, 2, 0).startsWith("minecraft:oak_door[facing=south,half=upper"));
        assertTrue(t.stateAt(2, 2, 0).startsWith("minecraft:glass_pane"), "a window beside the door");
        assertTrue(t.stateAt(4, 2, 6).startsWith("minecraft:glass_pane"), "and one on the back wall");
        assertTrue(t.stateAt(4, 3, 3).startsWith("minecraft:lantern"));
        assertEquals("minecraft:dark_oak_planks", t.stateAt(4, 8, 3), "7 deep means a ridge row in the middle: 4 layers above the plate");
        assertTrue(t.stateAt(4, 5, 0).contains("stairs[facing=south"), "lowest roof row slopes up to the south");
        assertTrue(t.stateAt(4, 5, 6).contains("stairs[facing=north"));
        assertEquals("minecraft:oak_planks", t.stateAt(0, 6, 3), "gable end filled with wall blocks");
        assertEquals("minecraft:air", t.stateAt(4, 2, 3), "the room is hollow");
    }

    @Test
    void flatRoofHasAParapetAndNoRidge() throws GeneratorException {
        GeneratorRegistry.Design d = design("house", "roof", "flat", "floors", "2");
        assertEquals(8 + 2, d.size()[1]);
        Template t = registry.build(d);
        assertEquals("minecraft:dark_oak_planks", t.stateAt(0, 9, 0));
        assertEquals(Template.SKIP, t.stateAt(4, 9, 3), "nothing in the middle of the roof");
    }

    // ---- can a player walk where the design says they should? ----

    private static boolean passable(String state) {
        return state.equals("minecraft:air") || state.equals(Template.SKIP) || state.contains("_door[") || state.startsWith("minecraft:ladder")
                || state.startsWith("minecraft:lantern");
    }

    /**
     * Cells a player can stand in, reached from {@code start} by walking, stepping up one block and climbing ladders. A cell
     * counts when its feet and head cell are passable and it has a floor or a ladder. Outside the template everything is open ground.
     */
    private static Set<String> reachable(Template t, int[] start, boolean closedX) {
        Set<String> seen = new HashSet<>();
        ArrayDeque<int[]> queue = new ArrayDeque<>();
        queue.add(start);
        seen.add(key(start));
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!queue.isEmpty()) {
            int[] c = queue.poll();
            List<int[]> next = new java.util.ArrayList<>();
            for (int[] dir : dirs) {
                for (int dy : new int[]{0, 1, -1}) {
                    int[] n = {c[0] + dir[0], c[1] + dy, c[2] + dir[1]};
                    // stepping up needs room for the jump, except onto a stair, which a player walks up in half steps
                    boolean stairs = dy == 1 && cell(t, n[0], n[1] - 1, n[2]).contains("_stairs");
                    if (dy == 1 && !stairs && !passable(cell(t, c[0], c[1] + 2, c[2]))) {
                        continue;
                    }
                    next.add(n);
                }
            }
            if (isLadder(t, c[0], c[1], c[2])) {
                next.add(new int[]{c[0], c[1] + 1, c[2]});
                next.add(new int[]{c[0], c[1] - 1, c[2]});
            }
            for (int[] n : next) {
                boolean inside = n[0] >= (closedX ? 0 : -1) && n[0] <= (closedX ? t.sizeX() - 1 : t.sizeX()) && n[2] >= -1 && n[2] <= t.sizeZ() && n[1] <= t.sizeY() + 2;
                if (!inside || n[1] < 1 || !standable(t, n) || !seen.add(key(n))) {
                    continue;
                }
                queue.add(n);
            }
        }
        return seen;
    }

    private static String key(int[] c) {
        return c[0] + "," + c[1] + "," + c[2];
    }

    private static String cell(Template t, int x, int y, int z) {
        if (x < 0 || y < 0 || z < 0 || x >= t.sizeX() || y >= t.sizeY() || z >= t.sizeZ()) {
            return Template.SKIP;
        }
        return t.stateAt(x, y, z);
    }

    private static boolean isLadder(Template t, int x, int y, int z) {
        return cell(t, x, y, z).startsWith("minecraft:ladder");
    }

    private static boolean standable(Template t, int[] c) {
        String feet = cell(t, c[0], c[1], c[2]);
        String head = cell(t, c[0], c[1] + 1, c[2]);
        if (!passable(feet) || !passable(head)) {
            return false;
        }
        if (isLadder(t, c[0], c[1], c[2])) {
            return true;
        }
        String below = cell(t, c[0], c[1] - 1, c[2]);
        boolean outside = c[0] < 0 || c[2] < 0 || c[0] >= t.sizeX() || c[2] >= t.sizeZ();
        return !passable(below) || (outside && c[1] == 1);
    }

    @Test
    void everyFloorOfAHouseCanBeReachedFromTheFrontDoor() throws GeneratorException {
        for (int floors = 1; floors <= 4; floors++) {
            for (int[] size : new int[][]{{7, 5}, {9, 7}, {21, 21}, {8, 6}}) {
                Template t = registry.build(design("house", "width", String.valueOf(size[0]), "depth", String.valueOf(size[1]), "floors", String.valueOf(floors)));
                Set<String> reached = reachable(t, new int[]{size[0] / 2, 1, -1}, false);
                for (int f = 0; f < floors; f++) {
                    String room = 1 + "," + (f * 4 + 1) + "," + 1;
                    assertTrue(reached.contains(room), size[0] + "x" + size[1] + " floor " + (f + 1) + " is not reachable");
                }
            }
        }
    }

    @Test
    void theTowerRoofAndEveryFloorAreReachableByLadder() throws GeneratorException {
        for (int size : new int[]{5, 7, 15}) {
            for (int h : new int[]{8, 18, 19, 64}) {
                Template t = registry.build(design("tower", "size", String.valueOf(size), "height", String.valueOf(h)));
                Set<String> reached = reachable(t, new int[]{size / 2, 1, -1}, false);
                assertTrue(reached.contains((size / 2) + "," + (h + 1) + "," + (size / 2)), size + "x" + h + ": the roof is not reachable");
                for (int y = 6; y <= h - 4; y += 6) {
                    assertTrue(reached.contains("1," + (y + 1) + ",1"), size + "x" + h + ": floor at " + y + " is not reachable");
                }
            }
        }
    }

    @Test
    void theWallWalkwayIsReachableAndTheGateLetsYouThrough() throws GeneratorException {
        Template t = registry.build(design("wall", "length", "24", "height", "6", "gate", "gate"));
        Set<String> reached = reachable(t, new int[]{12, 1, -1}, true);
        assertTrue(reached.contains("12,1,5"), "through the gate to the inside");
        assertTrue(reached.contains("20,7,2"), "up a ladder and along the walkway");
        Template closed = registry.build(design("wall", "length", "24", "height", "6"));
        Set<String> outsideOnly = reachable(closed, new int[]{12, 1, -1}, true);
        assertFalse(outsideOnly.contains("12,1,5"), "no gate, no way through");
    }
}
