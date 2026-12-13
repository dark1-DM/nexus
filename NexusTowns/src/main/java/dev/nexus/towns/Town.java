package dev.nexus.towns;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** A town: residents, a treasury (money lives in the economy, the number here is the books), plots. Its id is also the owner id of its claims. */
public final class Town {

    public enum Role {
        RESIDENT, ASSISTANT, MAYOR;

        public boolean atLeast(Role other) {
            return ordinal() >= other.ordinal();
        }
    }

    public static final class Resident {
        private final UUID id;
        private volatile String name;
        private volatile Role role;
        private final long joinedAt;

        public Resident(UUID id, String name, Role role, long joinedAt) {
            this.id = id;
            this.name = name;
            this.role = role;
            this.joinedAt = joinedAt;
        }

        public UUID id() {
            return id;
        }

        public String name() {
            return name;
        }

        public void name(String name) {
            this.name = name;
        }

        public Role role() {
            return role;
        }

        void role(Role role) {
            this.role = role;
        }

        public long joinedAt() {
            return joinedAt;
        }
    }

    /** A plot is one chunk of the town. It has a row only while it is for sale or owned. */
    public record Plot(String key, UUID owner, long priceCents) {
    }

    private final UUID id;
    private volatile String name;
    private volatile UUID mayor;
    private final long createdAt;
    private volatile boolean open;
    private volatile long taxCents;
    private volatile long treasuryCents;
    private volatile String homeWorld = "";
    private volatile int homeX;
    private volatile int homeZ;
    private final Map<UUID, Resident> residents = new ConcurrentHashMap<>();
    private final Map<String, Plot> plots = new ConcurrentHashMap<>();

    public Town(UUID id, String name, UUID mayor, long createdAt, boolean open, long taxCents, long treasuryCents) {
        this.id = id;
        this.name = name;
        this.mayor = mayor;
        this.createdAt = createdAt;
        this.open = open;
        this.taxCents = taxCents;
        this.treasuryCents = treasuryCents;
    }

    public UUID id() {
        return id;
    }

    /** The chunk the town was founded in: claimed again at start-up if a crash lost the claim. */
    public void home(String world, int x, int z) {
        this.homeWorld = world;
        this.homeX = x;
        this.homeZ = z;
    }

    public String homeWorld() {
        return homeWorld;
    }

    public int homeX() {
        return homeX;
    }

    public int homeZ() {
        return homeZ;
    }

    public String name() {
        return name;
    }

    void name(String name) {
        this.name = name;
    }

    public UUID mayor() {
        return mayor;
    }

    void mayor(UUID mayor) {
        this.mayor = mayor;
    }

    public long createdAt() {
        return createdAt;
    }

    public boolean open() {
        return open;
    }

    void open(boolean open) {
        this.open = open;
    }

    public long taxCents() {
        return taxCents;
    }

    void taxCents(long cents) {
        this.taxCents = cents;
    }

    public long treasuryCents() {
        return treasuryCents;
    }

    void treasuryCents(long cents) {
        this.treasuryCents = cents;
    }

    public Map<UUID, Resident> residents() {
        return residents;
    }

    public Resident resident(UUID id) {
        return residents.get(id);
    }

    public Map<String, Plot> plots() {
        return plots;
    }

    public Role roleOf(UUID player) {
        Resident r = residents.get(player);
        return r == null ? null : r.role();
    }
}
