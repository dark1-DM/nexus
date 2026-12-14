package dev.nexus.duels;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** A match that is running on this server. All state changes happen on the main thread. */
public final class Match {

    public enum Phase { PREPARING, COUNTDOWN, FIGHTING, ENDED }

    private final String id;
    private final UUID first;
    private final UUID second;
    private final String firstName;
    private final String secondName;
    private final Arena arena;
    private final long wagerCents;
    private final int bestOf;
    private final boolean ranked;
    private final long startedAt;
    private final Set<UUID> spectators = ConcurrentHashMap.newKeySet();
    private Phase phase = Phase.PREPARING;
    private int countdown;
    private int firstWins;
    private int secondWins;

    public Match(String id, UUID first, String firstName, UUID second, String secondName, Arena arena, long wagerCents, int bestOf, boolean ranked, long startedAt) {
        this.id = id;
        this.first = first;
        this.firstName = firstName;
        this.second = second;
        this.secondName = secondName;
        this.arena = arena;
        this.wagerCents = wagerCents;
        this.bestOf = bestOf;
        this.ranked = ranked;
        this.startedAt = startedAt;
    }

    public String id() {
        return id;
    }

    public UUID first() {
        return first;
    }

    public UUID second() {
        return second;
    }

    public String firstName() {
        return firstName;
    }

    public String secondName() {
        return secondName;
    }

    public Arena arena() {
        return arena;
    }

    public long wagerCents() {
        return wagerCents;
    }

    public int bestOf() {
        return bestOf;
    }

    public boolean ranked() {
        return ranked;
    }

    public long startedAt() {
        return startedAt;
    }

    public Set<UUID> spectators() {
        return spectators;
    }

    public Phase phase() {
        return phase;
    }

    public void phase(Phase p) {
        this.phase = p;
    }

    public int countdown() {
        return countdown;
    }

    public void countdown(int c) {
        this.countdown = c;
    }

    public int wins(UUID player) {
        return player.equals(first) ? firstWins : secondWins;
    }

    public void addWin(UUID player) {
        if (player.equals(first)) {
            firstWins++;
        } else {
            secondWins++;
        }
    }

    public boolean has(UUID player) {
        return first.equals(player) || second.equals(player);
    }

    public UUID other(UUID player) {
        return first.equals(player) ? second : first;
    }

    public String nameOf(UUID player) {
        return first.equals(player) ? firstName : secondName;
    }

    /** Wins needed to take the match. */
    public int target() {
        return bestOf / 2 + 1;
    }
}
