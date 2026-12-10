package dev.nexus.seasons;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** Fired on the main thread when the season of a world changes. */
public final class SeasonChangeEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final String world;
    private final Season from;
    private final Season to;

    public SeasonChangeEvent(String world, Season from, Season to) {
        this.world = world;
        this.from = from;
        this.to = to;
    }

    public String world() {
        return world;
    }

    /** The previous season, or null when the world had none before (first check after start). */
    public Season from() {
        return from;
    }

    public Season to() {
        return to;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
