package dev.nexus.alliances.event;

import dev.nexus.alliances.Org;
import dev.nexus.alliances.Relation;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** Two organisations changed relation (allied, war, truce, back to neutral). Fired on the main thread. */
public final class RelationChangedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Org a;
    private final Org b;
    private final Relation before;
    private final Relation after;

    public RelationChangedEvent(Org a, Org b, Relation before, Relation after) {
        this.a = a;
        this.b = b;
        this.before = before;
        this.after = after;
    }

    public Org a() {
        return a;
    }

    public Org b() {
        return b;
    }

    public Relation before() {
        return before;
    }

    public Relation after() {
        return after;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
