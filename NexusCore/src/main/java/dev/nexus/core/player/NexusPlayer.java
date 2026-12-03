package dev.nexus.core.player;

import java.util.UUID;

/**
 * Shared player profile kept by NexusCore for every player who has joined.
 * Instances for online players are cached and updated by NexusCore; treat them as read-only.
 */
public final class NexusPlayer {

    private final UUID uuid;
    private volatile String name;
    private final long firstJoin;
    private volatile long lastSeen;
    private volatile long storedPlaytimeSeconds;
    private volatile long sessionStart;
    private volatile boolean bedrock;
    private final boolean newPlayer;

    public NexusPlayer(UUID uuid, String name, long firstJoin, long lastSeen, long playtimeSeconds,
                       boolean bedrock, boolean newPlayer) {
        this.uuid = uuid;
        this.name = name;
        this.firstJoin = firstJoin;
        this.lastSeen = lastSeen;
        this.storedPlaytimeSeconds = playtimeSeconds;
        this.bedrock = bedrock;
        this.newPlayer = newPlayer;
    }

    public UUID uuid() {
        return uuid;
    }

    public String name() {
        return name;
    }

    /** Epoch millis of the player's first join. */
    public long firstJoin() {
        return firstJoin;
    }

    /** Epoch millis of the player's last quit (or of the last save while online). */
    public long lastSeen() {
        return lastSeen;
    }

    /** Whether this profile was created during the current login (first time on the server). */
    public boolean isNewPlayer() {
        return newPlayer;
    }

    public boolean isBedrock() {
        return bedrock;
    }

    /** Total playtime in seconds, including the current session. */
    public long playtimeSeconds() {
        long start = sessionStart;
        long session = start > 0 ? (System.currentTimeMillis() - start) / 1000L : 0;
        return storedPlaytimeSeconds + Math.max(0, session);
    }

    public boolean isOnlineSession() {
        return sessionStart > 0;
    }

    // ---- internal state changes made by PlayerDataService ----

    void setName(String name) {
        this.name = name;
    }

    void setBedrock(boolean bedrock) {
        this.bedrock = bedrock;
    }

    void startSession(long now) {
        this.sessionStart = now;
    }

    /** Folds the running session into stored playtime and restarts the session clock at {@code now}. */
    synchronized void checkpoint(long now, boolean keepSession) {
        long start = sessionStart;
        if (start > 0) {
            storedPlaytimeSeconds += Math.max(0, (now - start) / 1000L);
            // keep the remainder so no milliseconds are lost between checkpoints
            long remainder = (now - start) % 1000L;
            sessionStart = keepSession ? now - remainder : 0;
        }
        lastSeen = now;
    }

    long storedPlaytimeSeconds() {
        return storedPlaytimeSeconds;
    }
}
