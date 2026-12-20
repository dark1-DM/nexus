package dev.nexus.dungeons;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** A party being asked whether it is ready to enter. The leader counts as ready from the start. */
public final class ReadyCheck {

    private final DungeonDefinition def;
    private final DungeonDefinition.Difficulty difficulty;
    private final UUID leader;
    private final Map<UUID, String> members = new LinkedHashMap<>();
    private final Map<UUID, Boolean> ready = new LinkedHashMap<>();
    private final long expiresAt;

    ReadyCheck(DungeonDefinition def, DungeonDefinition.Difficulty difficulty, UUID leader, Map<UUID, String> members, long expiresAt) {
        this.def = def;
        this.difficulty = difficulty;
        this.leader = leader;
        this.members.putAll(members);
        members.keySet().forEach(id -> ready.put(id, id.equals(leader)));
        this.expiresAt = expiresAt;
    }

    public DungeonDefinition definition() {
        return def;
    }

    public DungeonDefinition.Difficulty difficulty() {
        return difficulty;
    }

    public UUID leader() {
        return leader;
    }

    public Map<UUID, String> members() {
        return members;
    }

    public boolean isReady(UUID id) {
        return ready.getOrDefault(id, false);
    }

    void set(UUID id, boolean value) {
        if (ready.containsKey(id)) {
            ready.put(id, value);
        }
    }

    public boolean allReady() {
        return ready.values().stream().allMatch(Boolean::booleanValue);
    }

    public long expiresAt() {
        return expiresAt;
    }

    public int readyCount() {
        return (int) ready.values().stream().filter(Boolean::booleanValue).count();
    }
}
