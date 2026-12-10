package dev.nexus.instances;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** An instance world is loaded and ready for players. Fired on the main thread. */
public final class InstanceCreatedEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final Instance instance;

    public InstanceCreatedEvent(Instance instance) {
        this.instance = instance;
    }

    public Instance instance() {
        return instance;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
