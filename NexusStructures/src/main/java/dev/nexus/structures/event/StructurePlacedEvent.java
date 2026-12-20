package dev.nexus.structures.event;

import dev.nexus.structures.Placement;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** Fired on the main thread when a placement (or a regeneration of one) has finished. */
public final class StructurePlacedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Placement placement;
    private final boolean regenerated;

    public StructurePlacedEvent(Placement placement, boolean regenerated) {
        this.placement = placement;
        this.regenerated = regenerated;
    }

    public Placement placement() {
        return placement;
    }

    public boolean regenerated() {
        return regenerated;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
