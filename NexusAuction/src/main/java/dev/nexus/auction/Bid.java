package dev.nexus.auction;

import java.util.UUID;

/**
 * Bidding state of a listing sold by auction (Stage 5). The listing's price is the starting bid. {@code amount} is
 * the highest bid so far (0 = none) and is held from {@code bidder}'s balance until they are outbid, the auction is
 * removed or it ends. {@code count} also serves as a version: a bid only succeeds when nobody bid in between.
 */
public record Bid(String listingId, double amount, UUID bidder, String bidderName, int count) {

    public static Bid none(String listingId) {
        return new Bid(listingId, 0, null, null, 0);
    }

    public boolean hasBids() {
        return bidder != null && count > 0;
    }

    public Bid next(double newAmount, UUID newBidder, String name) {
        return new Bid(listingId, newAmount, newBidder, name, count + 1);
    }
}
