package dev.nexus.structures.event;

import dev.nexus.structures.Placement;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** Fired when a placement has been rolled back and its record removed. */
public final class StructureUndoneEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Placement placement;

    public StructureUndoneEvent(Placement placement) {
        this.placement = placement;
    }

    public Placement placement() {
        return placement;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
