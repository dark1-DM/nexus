package dev.nexus.auction.event;

import dev.nexus.auction.Listing;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

/**
 * Fired on the main thread after a sale is complete: recorded in the database, the seller paid and the item delivered
 * (or put in the buyer's collection box). {@link Listing#buyerName()} is the buyer.
 */
public final class AuctionSoldEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Listing listing;
    private final double sellerReceived;

    public AuctionSoldEvent(Listing listing, double sellerReceived) {
        this.listing = listing;
        this.sellerReceived = sellerReceived;
    }

    public Listing getListing() {
        return listing;
    }

    /** What the seller got after tax. */
    public double getSellerReceived() {
        return sellerReceived;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
