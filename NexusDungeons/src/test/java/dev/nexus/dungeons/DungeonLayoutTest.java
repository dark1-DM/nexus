package dev.nexus.dungeons;

import dev.nexus.structures.TemplateMeta;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class DungeonLayoutTest {

    private static TemplateMeta.Connector c(int x, int z, String facing) {
        return new TemplateMeta.Connector(x, 1, z, facing);
    }

    /** A 9x5x9 room with a doorway in the middle of its north and south wall, like the crypt room that ships with Structures. */
    private static DungeonLayout.RoomShape corridorRoom(String id) {
        return new DungeonLayout.RoomShape(id, 9, 5, 9, List.of(c(4, 0, "north"), c(4, 8, "south")));
    }

    /** An 11x5x11 hall with a doorway in every wall. */
    private static DungeonLayout.RoomShape hall(String id) {
        return new DungeonLayout.RoomShape(id, 11, 5, 11, List.of(c(5, 0, "north"), c(10, 5, "east"), c(5, 10, "south"), c(0, 5, "west")));
    }

    private final Map<String, DungeonLayout.RoomShape> shapes = new HashMap<>();

    private DungeonLayout.Shapes lookup() {
        return shapes::get;
    }

    private DungeonLayout.Spec spec(int rooms, long seed) {
        return new DungeonLayout.Spec("entrance", "boss", List.of(new DungeonDefinition.Weighted("hall", 3), new DungeonDefinition.Weighted("corridor", 1)), rooms, seed);
    }

    private void standardShapes() {
        shapes.put("entrance", corridorRoom("entrance"));
        shapes.put("boss", hall("boss"));
        shapes.put("hall", hall("hall"));
        shapes.put("corridor", corridorRoom("corridor"));
    }

    private static boolean sameCell(DungeonLayout.Port a, DungeonLayout.Port b) {
        return a.x() == b.x() && a.y() == b.y() && a.z() == b.z();
    }

    @Test
    void buildsAnEntranceTheRequestedRoomsAndABossRoom() {
        standardShapes();
        DungeonLayout.Plan plan = DungeonLayout.generate(spec(4, 1), lookup()).orElseThrow();
        assertEquals(6, plan.rooms().size());
        assertEquals("entrance", plan.rooms().get(0).role());
        assertEquals("boss", plan.rooms().get(5).role());
        assertEquals(5, plan.doors().size());
        for (int i = 1; i < 5; i++) {
            assertEquals("room", plan.rooms().get(i).role());
        }
    }

    @Test
    void neighbouringDoorwaysMeetFaceToFaceAtTheSameHeight() {
        standardShapes();
        for (long seed = 0; seed < 40; seed++) {
            DungeonLayout.Plan plan = DungeonLayout.generate(spec(4, seed), lookup()).orElseThrow();
            for (DungeonLayout.Door d : plan.doors()) {
                assertEquals(d.a().y(), d.b().y(), "seed " + seed);
                assertEquals(d.a().x() + d.a().dx(), d.b().x(), "seed " + seed);
                assertEquals(d.a().z() + d.a().dz(), d.b().z(), "seed " + seed);
                assertEquals(DungeonLayout.opposite(d.a().facing()), d.b().facing(), "seed " + seed);
            }
        }
    }

    @Test
    void roomsNeverOverlap() {
        standardShapes();
        for (long seed = 0; seed < 60; seed++) {
            DungeonLayout.Plan plan = DungeonLayout.generate(spec(6, seed), lookup()).orElseThrow();
            for (int i = 0; i < plan.rooms().size(); i++) {
                for (int j = i + 1; j < plan.rooms().size(); j++) {
                    assertFalse(plan.rooms().get(i).overlaps(plan.rooms().get(j)), "seed " + seed + " rooms " + i + " and " + j);
                }
            }
        }
    }

    @Test
    void theSameSeedGivesTheSameDungeon() {
        standardShapes();
        assertEquals(DungeonLayout.generate(spec(5, 99), lookup()), DungeonLayout.generate(spec(5, 99), lookup()));
        assertNotEquals(DungeonLayout.generate(spec(5, 99), lookup()), DungeonLayout.generate(spec(5, 100), lookup()));
    }

    @Test
    void everyUnusedDoorwayIsSealedAndNoUsedOneIs() {
        standardShapes();
        for (long seed = 0; seed < 30; seed++) {
            DungeonLayout.Plan plan = DungeonLayout.generate(spec(4, seed), lookup()).orElseThrow();
            int ports = plan.rooms().stream().mapToInt(r -> r.ports().size()).sum();
            assertEquals(ports, plan.seals().size() + plan.doors().size() * 2, "seed " + seed);
            for (DungeonLayout.Door d : plan.doors()) {
                assertTrue(plan.seals().stream().noneMatch(s -> sameCell(s, d.a()) || sameCell(s, d.b())), "seed " + seed);
            }
        }
    }

    @Test
    void doorsAreOrderedAlongTheChain() {
        standardShapes();
        DungeonLayout.Plan plan = DungeonLayout.generate(spec(3, 5), lookup()).orElseThrow();
        for (int i = 0; i < plan.doors().size(); i++) {
            assertEquals(i, plan.doors().get(i).from());
            assertEquals(i + 1, plan.doors().get(i).to());
        }
    }

    @Test
    void aRoomWithOnlyOneDoorwayIsNeverUsedInTheMiddle() {
        standardShapes();
        shapes.put("dead_end", new DungeonLayout.RoomShape("dead_end", 7, 5, 7, List.of(c(3, 0, "north"))));
        DungeonLayout.Spec s = new DungeonLayout.Spec("entrance", "boss", List.of(new DungeonDefinition.Weighted("dead_end", 1), new DungeonDefinition.Weighted("hall", 1)), 3, 3);
        DungeonLayout.Plan plan = DungeonLayout.generate(s, lookup()).orElseThrow();
        assertTrue(plan.rooms().stream().noneMatch(r -> r.template().equals("dead_end")));
    }

    @Test
    void failsCleanlyWhenATemplateIsMissingOrHasNoDoorways() {
        standardShapes();
        shapes.remove("boss");
        assertTrue(DungeonLayout.generate(spec(2, 1), lookup()).isEmpty());
        shapes.put("boss", new DungeonLayout.RoomShape("boss", 9, 5, 9, List.of()));
        assertTrue(DungeonLayout.generate(spec(2, 1), lookup()).isEmpty());
    }

    @Test
    void anImpossibleLayoutGivesUpInsteadOfSpinning() {
        // every room has a single doorway on the same wall: a chain longer than two rooms cannot be built
        shapes.put("entrance", new DungeonLayout.RoomShape("entrance", 5, 5, 5, List.of(c(2, 0, "north"))));
        shapes.put("boss", new DungeonLayout.RoomShape("boss", 5, 5, 5, List.of(c(2, 4, "south"))));
        shapes.put("hall", new DungeonLayout.RoomShape("hall", 5, 5, 5, List.of(c(2, 0, "north"), c(2, 0, "north"))));
        long start = System.nanoTime();
        Optional<DungeonLayout.Plan> plan = DungeonLayout.generate(new DungeonLayout.Spec("entrance", "boss", List.of(new DungeonDefinition.Weighted("hall", 1)), 8, 1), lookup());
        assertTrue(plan.isEmpty());
        assertTrue((System.nanoTime() - start) / 1_000_000 < 5000, "gave up in reasonable time");
    }

    @Test
    void zeroMiddleRoomsConnectsEntranceToBoss() {
        standardShapes();
        DungeonLayout.Plan plan = DungeonLayout.generate(spec(0, 2), lookup()).orElseThrow();
        assertEquals(2, plan.rooms().size());
        assertEquals(1, plan.doors().size());
    }

    @Test
    void verticalOffsetsOfConnectorsAreFollowed() {
        shapes.put("entrance", new DungeonLayout.RoomShape("entrance", 9, 8, 9, List.of(new TemplateMeta.Connector(4, 3, 0, "north"))));
        shapes.put("boss", new DungeonLayout.RoomShape("boss", 9, 5, 9, List.of(new TemplateMeta.Connector(4, 1, 8, "south"))));
        DungeonLayout.Plan plan = DungeonLayout.generate(new DungeonLayout.Spec("entrance", "boss", List.of(), 0, 1), lookup()).orElseThrow();
        assertEquals(2, plan.rooms().get(1).oy() - plan.rooms().get(0).oy() + 0, "the boss room is two blocks higher so the doorways line up");
    }

    @Test
    void rotationKeepsTheFootprintDimensionsConsistent() {
        shapes.put("long", new DungeonLayout.RoomShape("long", 15, 5, 7, List.of(c(0, 3, "west"), c(14, 3, "east"))));
        standardShapes();
        shapes.put("entrance", shapes.get("long"));
        for (long seed = 0; seed < 20; seed++) {
            DungeonLayout.Plan plan = DungeonLayout.generate(spec(3, seed), lookup()).orElseThrow();
            for (DungeonLayout.RoomPlan r : plan.rooms()) {
                boolean turned = r.rotation() == 90 || r.rotation() == 270;
                if (r.template().equals("long")) {
                    assertEquals(turned ? 7 : 15, r.width());
                    assertEquals(turned ? 15 : 7, r.depth());
                }
            }
        }
    }

    @Test
    void portsAreInsideTheirRoomsFootprint() {
        standardShapes();
        for (long seed = 0; seed < 25; seed++) {
            DungeonLayout.Plan plan = DungeonLayout.generate(spec(4, seed), lookup()).orElseThrow();
            for (DungeonLayout.RoomPlan r : plan.rooms()) {
                for (DungeonLayout.Port p : r.ports()) {
                    assertTrue(p.x() >= r.ox() && p.x() < r.ox() + r.width() && p.z() >= r.oz() && p.z() < r.oz() + r.depth(), "seed " + seed);
                }
            }
        }
        List<Integer> unused = new ArrayList<>();
        assertTrue(unused.isEmpty());
    }
}
