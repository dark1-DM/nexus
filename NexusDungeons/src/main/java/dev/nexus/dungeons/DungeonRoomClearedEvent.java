package dev.nexus.dungeons;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** A room objective was met and the door behind it opened (the last room is the boss room). */
public final class DungeonRoomClearedEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final DungeonRun run;
    private final int room;

    public DungeonRoomClearedEvent(DungeonRun run, int room) {
        this.run = run;
        this.room = room;
    }

    public DungeonRun run() {
        return run;
    }

    public int room() {
        return room;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
