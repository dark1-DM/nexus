package dev.nexus.dungeons;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** The rooms stand, the players are inside and the first door opens. */
public final class DungeonStartedEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final DungeonRun run;

    public DungeonStartedEvent(DungeonRun run) {
        this.run = run;
    }

    public DungeonRun run() {
        return run;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
