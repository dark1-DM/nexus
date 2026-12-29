package dev.nexus.events;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.List;

/** A competition ended; {@code ranking} is the full final ranking. */
public final class EventEndedEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final String id;
    private final String name;
    private final List<EventStore.Score> ranking;

    private final Boolean goalReached;

    public EventEndedEvent(String id, String name, List<EventStore.Score> ranking) {
        this(id, name, ranking, null);
    }

    public EventEndedEvent(String id, String name, List<EventStore.Score> ranking, Boolean goalReached) {
        this.goalReached = goalReached;
        this.id = id;
        this.name = name;
        this.ranking = ranking;
    }

    public String id() {
        return id;
    }

    public String name() {
        return name;
    }

    public List<EventStore.Score> ranking() {
        return ranking;
    }

    /** For a community goal whether it was reached; null for a competition. */
    public Boolean goalReached() {
        return goalReached;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
