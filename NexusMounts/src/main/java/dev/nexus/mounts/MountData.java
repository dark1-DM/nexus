package dev.nexus.mounts;

import java.util.UUID;

/** One mount a player owns. Changed on the main thread only; saved when marked dirty. */
public final class MountData {

    public final long id;
    public final UUID owner;
    public String kind;
    public String name;
    public int speed;
    public int jump;
    public int health;
    public final long createdAt;
    public long downedUntil;
    boolean dirty;

    public MountData(long id, UUID owner, String kind, String name, int speed, int jump, int health, long createdAt, long downedUntil) {
        this.id = id;
        this.owner = owner;
        this.kind = kind;
        this.name = name;
        this.speed = speed;
        this.jump = jump;
        this.health = health;
        this.createdAt = createdAt;
        this.downedUntil = downedUntil;
    }

    public void touch() {
        dirty = true;
    }
}
