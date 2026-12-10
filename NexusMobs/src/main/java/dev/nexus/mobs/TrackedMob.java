package dev.nexus.mobs;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** A living custom mob and who hurt it. */
public final class TrackedMob {
    public enum Source { COMMAND, SPAWNER, NATURAL, API, RESTORED }

    private final UUID entity;
    private final MobDefinition def;
    private final long spawnedAt;
    private final Source source;
    private final String spawnerId;
    private final Map<UUID, Double> damage = new ConcurrentHashMap<>();
    private volatile long lastAttack;

    TrackedMob(UUID entity, MobDefinition def, long spawnedAt, Source source, String spawnerId) {
        this.entity = entity;
        this.def = def;
        this.spawnedAt = spawnedAt;
        this.source = source;
        this.spawnerId = spawnerId;
    }

    public UUID entity() {
        return entity;
    }

    public MobDefinition def() {
        return def;
    }

    public long spawnedAt() {
        return spawnedAt;
    }

    public Source source() {
        return source;
    }

    public String spawnerId() {
        return spawnerId;
    }

    /** Damage dealt by each player, in health points (capped at what the mob could lose). */
    public Map<UUID, Double> damage() {
        return damage;
    }

    long lastAttack() {
        return lastAttack;
    }

    void lastAttack(long t) {
        this.lastAttack = t;
    }
}
