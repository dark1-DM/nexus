package dev.nexus.towns.event;

import dev.nexus.towns.Town;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** A town was founded or disbanded (see {@link #created()}). */
public final class TownEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Town town;
    private final boolean created;

    public TownEvent(Town town, boolean created) {
        this.town = town;
        this.created = created;
    }

    public Town town() {
        return town;
    }

    public boolean created() {
        return created;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
