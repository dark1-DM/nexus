package dev.nexus.rewards;

import java.util.HashMap;
import java.util.Map;

/** Reward data of one player (mutable, main thread only once loaded). */
public final class PlayerRewards {

    /** One playtime or rank reward: when it was last claimed and how many times. */
    public record Claim(long lastClaim, int times) {
    }

    int streak;
    int best;
    int total;
    long lastDaily;
    /** Playtime without AFK time, in seconds (-1 = not counted yet; seeded from the total playtime). */
    long activeSeconds = -1;
    final Map<String, Claim> claims = new HashMap<>();

    public int streak() {
        return streak;
    }

    public int best() {
        return best;
    }

    public int total() {
        return total;
    }

    public long lastDaily() {
        return lastDaily;
    }

    public long activeSeconds() {
        return Math.max(0, activeSeconds);
    }

    public Claim claim(String id) {
        return claims.get(id);
    }
}
