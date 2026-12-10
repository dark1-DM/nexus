package dev.nexus.instances;

import org.bukkit.World;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** One running (or preparing) instance. State changes only on the main thread. */
public final class Instance {

    public enum State { PREPARING, READY_TO_LOAD, POOLED, ACTIVE, CLOSING, CLOSED }

    private final String id;
    private final InstanceTemplate template;
    private final String worldName;
    private final long createdAt;
    private volatile State state = State.PREPARING;
    private volatile UUID owner;
    private final Set<UUID> allowed = ConcurrentHashMap.newKeySet();
    private volatile World world;
    private volatile long emptySince;
    private volatile long activatedAt;
    private volatile long bytes;
    private volatile boolean pooled;

    Instance(String id, InstanceTemplate template, String worldName, long now, boolean pooled) {
        this.id = id;
        this.template = template;
        this.worldName = worldName;
        this.createdAt = now;
        this.emptySince = now;
        this.pooled = pooled;
    }

    public String id() {
        return id;
    }

    public InstanceTemplate template() {
        return template;
    }

    public String worldName() {
        return worldName;
    }

    public long createdAt() {
        return createdAt;
    }

    public State state() {
        return state;
    }

    void state(State s) {
        this.state = s;
    }

    public UUID owner() {
        return owner;
    }

    void owner(UUID o) {
        this.owner = o;
    }

    /** Players allowed in. Empty means everyone who knows about it. */
    public Set<UUID> allowed() {
        return allowed;
    }

    public World world() {
        return world;
    }

    void world(World w) {
        this.world = w;
    }

    long emptySince() {
        return emptySince;
    }

    void emptySince(long t) {
        this.emptySince = t;
    }

    long activatedAt() {
        return activatedAt;
    }

    void activatedAt(long t) {
        this.activatedAt = t;
    }

    public long bytes() {
        return bytes;
    }

    void bytes(long b) {
        this.bytes = b;
    }

    public boolean pooled() {
        return pooled;
    }

    void pooled(boolean p) {
        this.pooled = p;
    }

    public int players() {
        World w = world;
        return w == null ? 0 : w.getPlayers().size();
    }

    public boolean active() {
        return state == State.ACTIVE;
    }
}
