package dev.nexus.dungeons;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** A run ended. {@code outcome} is COMPLETED, FAILED or ABORTED (aborted runs got their keys back). */
public final class DungeonEndedEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final DungeonRun run;
    private final String outcome;
    private final long durationMs;

    public DungeonEndedEvent(DungeonRun run, String outcome, long durationMs) {
        this.run = run;
        this.outcome = outcome;
        this.durationMs = durationMs;
    }

    public DungeonRun run() {
        return run;
    }

    public String outcome() {
        return outcome;
    }

    public long durationMs() {
        return durationMs;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
