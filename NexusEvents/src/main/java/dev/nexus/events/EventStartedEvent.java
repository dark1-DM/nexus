package dev.nexus.events;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/** A competition started. */
public final class EventStartedEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final String id;
    private final String name;

    public EventStartedEvent(String id, String name) {
        this.id = id;
        this.name = name;
    }

    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
