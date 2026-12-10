package dev.nexus.instances;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** An instance was closed and its world unloaded (files may still be deleting). Fired on the main thread. */
public final class InstanceClosedEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final Instance instance;
    private final String reason;

    public InstanceClosedEvent(Instance instance, String reason) {
        this.instance = instance;
        this.reason = reason;
    }

    public Instance instance() {
        return instance;
    }

    /** Why: manual, empty, expired, shutdown, failed. */
    public String reason() {
        return reason;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
