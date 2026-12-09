package dev.nexus.party.event;

import dev.nexus.party.Party;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** Base of the party events other plugins can listen to. All fire on the main thread after the change happened. */
public abstract class PartyEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Party party;

    protected PartyEvent(Party party) {
        this.party = party;
    }

    public Party party() {
        return party;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
