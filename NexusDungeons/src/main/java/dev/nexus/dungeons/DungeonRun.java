package dev.nexus.dungeons;

import dev.nexus.instances.Instance;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.boss.BossBar;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** The live state of one dungeon run. Main thread only. */
public final class DungeonRun {

    public enum Phase { PREPARING, ACTIVE, ENDING }

    /** A player in the run. {@code left} players are gone for good: they cannot come back in. */
    public static final class Member {
        final UUID id;
        final String name;
        int lives;
        boolean fallen;
        boolean left;
        long offlineSince;
        long protectedUntil;
        int deaths;

        Member(UUID id, String name, int lives) {
            this.id = id;
            this.name = name;
            this.lives = lives;
        }

        public UUID id() {
            return id;
        }

        public String name() {
            return name;
        }

        public int lives() {
            return lives;
        }

        public boolean fallen() {
            return fallen;
        }

        public boolean left() {
            return left;
        }

        public int deaths() {
            return deaths;
        }
    }

    /** The state of one room. */
    public static final class RoomState {
        final DungeonLayout.RoomPlan plan;
        final DungeonDefinition.RoomSettings settings;
        final boolean boss;
        boolean active;
        boolean cleared;
        long startedAt;
        long nextWave;
        final Set<UUID> mobs = new HashSet<>();
        UUID keeper;
        final List<Location> cells = new ArrayList<>();
        Location checkpoint;
        final Map<String, Location> switches = new LinkedHashMap<>();
        final Set<String> pressed = new HashSet<>();
        long switchesSince;
        Location chest;
        int wavesSpawned;

        RoomState(DungeonLayout.RoomPlan plan, DungeonDefinition.RoomSettings settings, boolean boss) {
            this.plan = plan;
            this.settings = settings;
            this.boss = boss;
        }

        public DungeonLayout.RoomPlan plan() {
            return plan;
        }

        public boolean cleared() {
            return cleared;
        }

        public boolean active() {
            return active;
        }

        public boolean boss() {
            return boss;
        }

        public int aliveMobs() {
            return mobs.size();
        }
    }

    final String id;
    final DungeonDefinition def;
    final DungeonDefinition.Difficulty difficulty;
    final long seed;
    final UUID leader;
    final Map<UUID, Member> members = new LinkedHashMap<>();
    final long createdAt;
    Phase phase = Phase.PREPARING;
    Instance instance;
    World world;
    DungeonLayout.Plan plan;
    int originX;
    int originY;
    int originZ;
    final List<Long> placements = new ArrayList<>();
    final List<RoomState> rooms = new ArrayList<>();
    int current;
    long startedAt;
    long endsAt;
    boolean completed;
    String endReason = "";
    BossBar bar;
    final Map<UUID, Double> bossDamage = new HashMap<>();
    int placeIndex;

    DungeonRun(String id, DungeonDefinition def, DungeonDefinition.Difficulty difficulty, long seed, UUID leader, long createdAt) {
        this.id = id;
        this.def = def;
        this.difficulty = difficulty;
        this.seed = seed;
        this.leader = leader;
        this.createdAt = createdAt;
    }

    public String id() {
        return id;
    }

    public DungeonDefinition definition() {
        return def;
    }

    public DungeonDefinition.Difficulty difficulty() {
        return difficulty;
    }

    public Phase phase() {
        return phase;
    }

    public UUID leader() {
        return leader;
    }

    public Map<UUID, Member> members() {
        return members;
    }

    public List<RoomState> rooms() {
        return rooms;
    }

    public int currentRoom() {
        return current;
    }

    public long startedAt() {
        return startedAt;
    }

    public Instance instance() {
        return instance;
    }

    public World world() {
        return world;
    }

    public DungeonLayout.Plan layout() {
        return plan;
    }

    public long seed() {
        return seed;
    }

    public boolean completed() {
        return completed;
    }

    /** Members who are still part of the run (not left, not timed out). */
    public List<Member> participants() {
        return members.values().stream().filter(m -> !m.left).toList();
    }

    public boolean everyoneDown() {
        return members.values().stream().allMatch(m -> m.left || m.fallen);
    }
}
