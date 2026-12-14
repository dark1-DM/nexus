package dev.nexus.pets;

import java.util.UUID;

/** One pet a player owns. Fields change on the main thread only; the service saves them when they are marked dirty. */
public final class PetData {

    public final long id;
    public final UUID owner;
    public String species;
    public String name;
    public int level;
    public long xp;
    public int happiness;
    public String skin;
    public final long createdAt;
    public long downedUntil;
    public long lastFed;
    boolean dirty;

    public PetData(long id, UUID owner, String species, String name, int level, long xp, int happiness, String skin, long createdAt, long downedUntil, long lastFed) {
        this.id = id;
        this.owner = owner;
        this.species = species;
        this.name = name;
        this.level = level;
        this.xp = xp;
        this.happiness = happiness;
        this.skin = skin;
        this.createdAt = createdAt;
        this.downedUntil = downedUntil;
        this.lastFed = lastFed;
    }

    public void touch() {
        dirty = true;
    }
}
