package dev.nexus.duels;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

/** A match ended. {@code winner} is null for a draw (time limit, crash recovery). Fired after the result is stored. */
public final class DuelFinishedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final String match;
    private final UUID winner;
    private final UUID loser;
    private final long wagerCents;
    private final boolean ranked;

    public DuelFinishedEvent(String match, UUID winner, UUID loser, long wagerCents, boolean ranked) {
        this.match = match;
        this.winner = winner;
        this.loser = loser;
        this.wagerCents = wagerCents;
        this.ranked = ranked;
    }

    public String match() {
        return match;
    }

    public UUID winner() {
        return winner;
    }

    public UUID loser() {
        return loser;
    }

    public long wagerCents() {
        return wagerCents;
    }

    public boolean ranked() {
        return ranked;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
