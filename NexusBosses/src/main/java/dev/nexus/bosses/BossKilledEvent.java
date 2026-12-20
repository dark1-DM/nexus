package dev.nexus.bosses;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/**
 * A boss died. The ranking is final; the kill is being written and the rewards of players who are online follow once it is stored.
 * {@code ranking} lists everybody the boss counted, including the players who were refused and why.
 */
public final class BossKilledEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final BossDefinition def;
    private final String key;
    private final String instanceKey;
    private final String killId;
    private final long durationMs;
    private final List<Ranking.Entry> ranking;

    public BossKilledEvent(BossDefinition def, String key, String instanceKey, String killId, long durationMs, List<Ranking.Entry> ranking) {
        this.def = def;
        this.key = key;
        this.instanceKey = instanceKey;
        this.killId = killId;
        this.durationMs = durationMs;
        this.ranking = ranking;
    }

    public BossDefinition definition() {
        return def;
    }

    public String key() {
        return key;
    }

    public String instanceKey() {
        return instanceKey;
    }

    public String killId() {
        return killId;
    }

    public long durationMs() {
        return durationMs;
    }

    public List<Ranking.Entry> ranking() {
        return ranking;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
