package dev.nexus.auction;

import org.bukkit.inventory.ItemStack;

import java.util.UUID;

/**
 * An auction listing. Items of expired, cancelled and removed listings wait in the seller's collection box until
 * {@code claimed}. {@code sellerNotified} records whether the seller has been told about a sale (or a removal).
 * A {@link Status#DELIVERY} row is not a listing but a bought item that didn't fit in the buyer's inventory: its
 * "seller" is the player who will collect it.
 */
public record Listing(String id, UUID seller, String sellerName, ItemStack item, double price, long createdAt,
                      long expiresAt, Status status, UUID buyer, String buyerName, long closedAt, boolean claimed,
                      boolean sellerNotified, double fee, double tax, String removedBy) {

    public enum Status { ACTIVE, SOLD, EXPIRED, CANCELLED, REMOVED, DELIVERY }

    /** Short id shown to players (first 8 characters). */
    public String shortId() {
        return id.substring(0, Math.min(8, id.length()));
    }

    public boolean isActive() {
        return status == Status.ACTIVE;
    }

    /** Waiting in the seller's (or, for deliveries, the buyer's) collection box. */
    public boolean isReturn() {
        return (status == Status.EXPIRED || status == Status.CANCELLED || status == Status.REMOVED
                || status == Status.DELIVERY) && !claimed;
    }

    public ItemStack itemCopy() {
        return item.clone();
    }

    public Listing close(Status newStatus, long at, String by) {
        return new Listing(id, seller, sellerName, item, price, createdAt, expiresAt, newStatus, buyer, buyerName, at,
                claimed, sellerNotified, fee, tax, by);
    }

    public Listing sold(UUID buyerId, String name, long at, boolean notified, double saleTax) {
        return new Listing(id, seller, sellerName, item, price, createdAt, expiresAt, Status.SOLD, buyerId, name, at,
                true, notified, fee, saleTax, removedBy);
    }

    public Listing withClaimed() {
        return new Listing(id, seller, sellerName, item, price, createdAt, expiresAt, status, buyer, buyerName, closedAt,
                true, sellerNotified, fee, tax, removedBy);
    }

    public Listing withExpiry(long at) {
        return new Listing(id, seller, sellerName, item, price, createdAt, at, status, buyer, buyerName, closedAt,
                claimed, sellerNotified, fee, tax, removedBy);
    }

    public Listing withNotified() {
        return notified(true);
    }

    public Listing notified(boolean value) {
        return new Listing(id, seller, sellerName, item, price, createdAt, expiresAt, status, buyer, buyerName, closedAt,
                claimed, value, fee, tax, removedBy);
    }

    /** A new active listing. */
    public static Listing create(UUID seller, String sellerName, ItemStack item, double price, long now, long duration,
                                 double fee) {
        return new Listing(UUID.randomUUID().toString(), seller, sellerName, item, price, now, now + duration,
                Status.ACTIVE, null, null, 0, false, true, fee, 0, null);
    }

    /** A bought item waiting in {@code recipient}'s collection box (see {@link Status#DELIVERY}). */
    public static Listing delivery(UUID recipient, String name, ItemStack item, Listing from, long now) {
        return new Listing(UUID.randomUUID().toString(), recipient, name, item, 0, now, now, Status.DELIVERY,
                from.seller(), from.sellerName(), now, false, true, 0, 0, null);
    }
}
