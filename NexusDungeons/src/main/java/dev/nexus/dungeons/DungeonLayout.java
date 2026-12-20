package dev.nexus.dungeons;

import dev.nexus.structures.Transform;
import dev.nexus.structures.TemplateMeta;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;

/**
 * Lays rooms out in a row of connected rooms: the entrance, a number of rooms drawn from the pool, and the boss room. Each next room
 * is attached to a free connector of the one before it, turned so the two doorways meet, and checked against every room placed so far.
 * Pure geometry (no server access), so the same seed always gives the same dungeon and the whole thing is tested without a server.
 */
public final class DungeonLayout {

    private static final String[] NAMES = {"north", "east", "south", "west"};
    private static final int[][] DIRS = {{0, -1}, {1, 0}, {0, 1}, {-1, 0}};
    private static final int MAX_NODES = 40_000;

    private DungeonLayout() {
    }

    /** What the planner needs to know about a template. */
    public record RoomShape(String id, int sizeX, int sizeY, int sizeZ, List<TemplateMeta.Connector> connectors) {
    }

    public interface Shapes {
        RoomShape shape(String templateId);
    }

    public record Spec(String entrance, String bossRoom, List<DungeonDefinition.Weighted> pool, int rooms, long seed) {
    }

    /** A connector (the lower cell of a one-wide doorway) in plan coordinates. {@code facing} points out of the room. */
    public record Port(int x, int y, int z, String facing) {
        public int dx() {
            return DIRS[index(facing)][0];
        }

        public int dz() {
            return DIRS[index(facing)][1];
        }
    }

    public record RoomPlan(int index, String template, String role, int rotation, int ox, int oy, int oz, int width, int height, int depth,
                           List<Port> ports) {
        public boolean contains(double x, double y, double z) {
            return x >= ox && x < ox + width && z >= oz && z < oz + depth && y >= oy - 1 && y < oy + height + 1;
        }

        boolean overlaps(RoomPlan o) {
            return ox < o.ox + o.width && o.ox < ox + width && oy < o.oy + o.height && o.oy < oy + height && oz < o.oz + o.depth && o.oz < oz + depth;
        }
    }

    /** The two doorway cells that connect room {@code from} and room {@code to}: {@code a} belongs to the first room, {@code b} to the second. */
    public record Door(int from, int to, Port a, Port b) {
    }

    public record Plan(List<RoomPlan> rooms, List<Door> doors, List<Port> seals) {
    }

    static int index(String facing) {
        for (int i = 0; i < NAMES.length; i++) {
            if (NAMES[i].equals(facing)) {
                return i;
            }
        }
        throw new IllegalArgumentException("facing must be north, east, south or west: " + facing);
    }

    static String opposite(String facing) {
        return NAMES[(index(facing) + 2) % 4];
    }

    /** Ports of a template placed with the given turn and origin. */
    static List<Port> portsOf(RoomShape s, int rotation, int ox, int oy, int oz) {
        Transform t = new Transform(rotation, false, false, s.sizeX(), s.sizeZ());
        List<Port> out = new ArrayList<>();
        for (TemplateMeta.Connector c : s.connectors()) {
            int f = index(c.facing().toLowerCase(java.util.Locale.ROOT));
            out.add(new Port(ox + t.x(c.x(), c.z()), oy + c.y(), oz + t.z(c.x(), c.z()), NAMES[t.facing(f)]));
        }
        return out;
    }

    private static RoomPlan plan(int index, RoomShape s, String role, int rotation, int ox, int oy, int oz) {
        Transform t = new Transform(rotation, false, false, s.sizeX(), s.sizeZ());
        return new RoomPlan(index, s.id(), role, rotation, ox, oy, oz, t.width(), s.sizeY(), t.depth(), portsOf(s, rotation, ox, oy, oz));
    }

    /**
     * Tries to build a layout. Empty when no arrangement was found (a template without usable connectors, or a pool that always
     * collides): the caller reports that dungeon as broken.
     */
    public static Optional<Plan> generate(Spec spec, Shapes shapes) {
        RoomShape entrance = shapes.shape(spec.entrance());
        RoomShape boss = shapes.shape(spec.bossRoom());
        if (entrance == null || boss == null || entrance.connectors().isEmpty() || boss.connectors().isEmpty()) {
            return Optional.empty();
        }
        List<RoomShape> pool = new ArrayList<>();
        List<Integer> weights = new ArrayList<>();
        for (DungeonDefinition.Weighted w : spec.pool()) {
            RoomShape s = shapes.shape(w.template());
            if (s != null && s.connectors().size() >= 2) {
                pool.add(s);
                weights.add(w.weight());
            }
        }
        if (pool.isEmpty() && spec.rooms() > 0) {
            return Optional.empty();
        }
        Search search = new Search(spec, new Random(spec.seed()), entrance, boss, pool, weights);
        return Optional.ofNullable(search.run());
    }

    private static final class Search {
        final Spec spec;
        final Random random;
        final RoomShape entrance;
        final RoomShape boss;
        final List<RoomShape> pool;
        final List<Integer> weights;
        final List<RoomPlan> rooms = new ArrayList<>();
        final List<Door> doors = new ArrayList<>();
        final List<List<Port>> used = new ArrayList<>();
        int nodes;

        Search(Spec spec, Random random, RoomShape entrance, RoomShape boss, List<RoomShape> pool, List<Integer> weights) {
            this.spec = spec;
            this.random = random;
            this.entrance = entrance;
            this.boss = boss;
            this.pool = pool;
            this.weights = weights;
        }

        Plan run() {
            // the entrance sits at the origin; the turn of the first room is random so layouts do not all start the same way
            int turn = random.nextInt(4) * 90;
            rooms.add(plan(0, entrance, "entrance", turn, 0, 0, 0));
            used.add(new ArrayList<>());
            if (!extend(1)) {
                return null;
            }
            List<Port> seals = new ArrayList<>();
            for (int i = 0; i < rooms.size(); i++) {
                for (Port p : rooms.get(i).ports()) {
                    if (!used.get(i).contains(p)) {
                        seals.add(p);
                    }
                }
            }
            return new Plan(List.copyOf(rooms), List.copyOf(doors), List.copyOf(seals));
        }

        boolean extend(int index) {
            if (index > spec.rooms() + 1) {
                return true;
            }
            boolean last = index == spec.rooms() + 1;
            RoomPlan prev = rooms.get(index - 1);
            List<Port> exits = new ArrayList<>(prev.ports());
            exits.removeAll(used.get(index - 1));
            if (index > 1) {
                // the connector the previous room was entered through is already used; keep the rest
                exits.removeIf(p -> used.get(index - 1).contains(p));
            }
            Collections.shuffle(exits, random);
            for (Port exit : exits) {
                for (RoomShape shape : candidates(last)) {
                    List<Integer> turns = new ArrayList<>(List.of(0, 90, 180, 270));
                    Collections.shuffle(turns, random);
                    for (int turn : turns) {
                        for (Port entry : portsOf(shape, turn, 0, 0, 0)) {
                            if (!entry.facing().equals(opposite(exit.facing()))) {
                                continue;
                            }
                            if (++nodes > MAX_NODES) {
                                return false;
                            }
                            // the entry cell of the new room sits right behind the exit cell of the previous one
                            int ox = exit.x() + exit.dx() - entry.x();
                            int oy = exit.y() - entry.y();
                            int oz = exit.z() + exit.dz() - entry.z();
                            RoomPlan candidate = plan(index, shape, last ? "boss" : "room", turn, ox, oy, oz);
                            if (rooms.stream().anyMatch(candidate::overlaps)) {
                                continue;
                            }
                            Port entryWorld = new Port(entry.x() + ox, entry.y() + oy, entry.z() + oz, entry.facing());
                            rooms.add(candidate);
                            used.add(new ArrayList<>(List.of(entryWorld)));
                            used.get(index - 1).add(exit);
                            doors.add(new Door(index - 1, index, exit, entryWorld));
                            if (extend(index + 1)) {
                                return true;
                            }
                            doors.removeLast();
                            used.get(index - 1).remove(exit);
                            used.removeLast();
                            rooms.removeLast();
                        }
                    }
                }
            }
            return false;
        }

        /** Shapes to try for the next room, most promising (by weight) first. */
        List<RoomShape> candidates(boolean last) {
            if (last) {
                return List.of(boss);
            }
            List<RoomShape> order = new ArrayList<>();
            List<RoomShape> left = new ArrayList<>(pool);
            List<Integer> w = new ArrayList<>(weights);
            while (!left.isEmpty()) {
                int total = w.stream().mapToInt(Integer::intValue).sum();
                int pick = random.nextInt(total);
                int i = 0;
                while (pick >= w.get(i)) {
                    pick -= w.get(i++);
                }
                order.add(left.remove(i));
                w.remove(i);
            }
            return order;
        }
    }
}
