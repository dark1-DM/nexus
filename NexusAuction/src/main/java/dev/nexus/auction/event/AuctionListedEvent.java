package dev.nexus.auction.event;

import dev.nexus.auction.Listing;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/** Fired on the main thread after a listing was stored in the database and is up for sale. */
public final class AuctionListedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Listing listing;

    public AuctionListedEvent(Listing listing) {
        this.listing = listing;
    }

    public Listing getListing() {
        return listing;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
