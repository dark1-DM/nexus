package dev.nexus.auction;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import dev.nexus.core.util.ItemSerializer;
import org.bukkit.inventory.ItemStack;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/**
 * Listing storage in the shared Nexus database (table {@code <prefix>auction_listings}).
 * <p>
 * Every change that moves an item or money is a conditional update inside a transaction
 * ({@code ... WHERE id = ? AND status = 'ACTIVE'}), so when two buyers (even on two servers sharing MySQL) race for
 * one listing, exactly one update succeeds and the other buyer is refunded.
 */
public final class ListingRepository {

    private static final List<String> COLUMNS = List.of("id", "seller", "seller_name", "item", "price", "created_at",
            "expires_at", "status", "buyer", "buyer_name", "closed_at", "claimed", "seller_notified", "fee", "tax",
            "removed_by");
    private static final String ORDER_TIME = "CASE WHEN closed_at > 0 THEN closed_at ELSE created_at END";

    private final DatabaseService db;
    private final String table;
    private final String bidTable;
    private final Logger log;

    public ListingRepository(DatabaseService db, Logger log) throws SQLException {
        this.db = db;
        this.log = log;
        this.table = db.table("auction_listings");
        String text = db.type().name().equals("MYSQL") ? "MEDIUMTEXT" : "TEXT";
        db.migrate("auction", List.of(
                Migration.of(1, "create auction listings", db, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + table + " ("
                                + "id CHAR(36) NOT NULL PRIMARY KEY, "
                                + "seller CHAR(36) NOT NULL, "
                                + "seller_name VARCHAR(16) NOT NULL, "
                                + "item " + text + " NOT NULL, "
                                + "price DOUBLE NOT NULL, "
                                + "created_at BIGINT NOT NULL, "
                                + "expires_at BIGINT NOT NULL, "
                                + "status VARCHAR(16) NOT NULL, "
                                + "buyer CHAR(36) NULL, "
                                + "buyer_name VARCHAR(16) NULL, "
                                + "closed_at BIGINT NOT NULL, "
                                + "claimed INT NOT NULL, "
                                + "seller_notified INT NOT NULL)",
                        "CREATE INDEX " + d.table("auction_status_idx") + " ON " + table
                                + " (status, claimed, seller_notified)")),
                Migration.of(2, "listing fee, sales tax, staff removals and history indexes", db, d -> List.of(
                        "ALTER TABLE " + table + " ADD COLUMN fee DOUBLE NOT NULL DEFAULT 0",
                        "ALTER TABLE " + table + " ADD COLUMN tax DOUBLE NOT NULL DEFAULT 0",
                        "ALTER TABLE " + table + " ADD COLUMN removed_by VARCHAR(16) NULL",
                        "CREATE INDEX " + d.table("auction_seller_idx") + " ON " + table + " (seller, closed_at)",
                        "CREATE INDEX " + d.table("auction_buyer_idx") + " ON " + table + " (buyer, closed_at)",
                        "CREATE INDEX " + d.table("auction_sold_idx") + " ON " + table + " (status, closed_at)")),
                Migration.of(3, "bidding auctions", db, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + d.table("auction_bids") + " ("
                                + "listing_id CHAR(36) NOT NULL PRIMARY KEY, "
                                + "bid DOUBLE NOT NULL, "
                                + "bidder CHAR(36) NULL, "
                                + "bidder_name VARCHAR(16) NULL, "
                                + "bids INT NOT NULL)"))));
        this.bidTable = db.table("auction_bids");
    }

    /** Bidding state of every active auction-mode listing. */
    public java.util.Map<String, Bid> loadBids() throws SQLException {
        java.util.Map<String, Bid> out = new java.util.HashMap<>();
        db.select("SELECT b.listing_id, b.bid, b.bidder, b.bidder_name, b.bids FROM " + bidTable + " b JOIN " + table
                + " l ON l.id = b.listing_id WHERE l.status = 'ACTIVE'", rs -> {
                    Bid b = mapBid(rs);
                    out.put(b.listingId(), b);
                    return null;
                });
        return out;
    }

    /** The stored bidding state of one listing (null when it is not an auction). */
    public CompletableFuture<Bid> bid(String listingId) {
        return db.selectAsync("SELECT listing_id, bid, bidder, bidder_name, bids FROM " + bidTable
                + " WHERE listing_id = ?", ListingRepository::mapBid, listingId)
                .thenApply(list -> list.isEmpty() ? null : list.getFirst());
    }

    private static Bid mapBid(ResultSet rs) throws SQLException {
        String bidder = rs.getString("bidder");
        return new Bid(rs.getString("listing_id"), rs.getDouble("bid"),
                bidder == null ? null : UUID.fromString(bidder), rs.getString("bidder_name"), rs.getInt("bids"));
    }

    /** Inserts a new auction-mode listing together with its (empty) bidding row, in one transaction. */
    public CompletableFuture<Void> insertAuction(Listing l) {
        String sql = "INSERT INTO " + table + " (" + String.join(", ", COLUMNS) + ") VALUES ("
                + String.join(", ", COLUMNS.stream().map(c -> "?").toList()) + ")";
        return db.transactionAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                DatabaseService.bind(ps, values(l));
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + bidTable
                    + " (listing_id, bid, bidder, bidder_name, bids) VALUES (?, 0, NULL, NULL, 0)")) {
                DatabaseService.bind(ps, l.id());
                ps.executeUpdate();
            }
            return null;
        });
    }

    /**
     * Records a bid if nobody bid since {@code previous} and the listing is still active; when {@code newExpiry} is
     * later than the stored end time, the auction is extended (snipe protection). False when the bid lost a race.
     */
    public CompletableFuture<Boolean> placeBid(Bid previous, Bid next, long newExpiry) {
        return db.transactionAsync(c -> {
            int changed;
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + bidTable
                    + " SET bid = ?, bidder = ?, bidder_name = ?, bids = ? WHERE listing_id = ? AND bids = ? AND EXISTS ("
                    + "SELECT 1 FROM " + table + " WHERE id = ? AND status = 'ACTIVE')")) {
                DatabaseService.bind(ps, next.amount(), next.bidder(), next.bidderName(), next.count(),
                        next.listingId(), previous.count(), next.listingId());
                changed = ps.executeUpdate();
            }
            if (changed != 1) {
                return false;
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + table
                    + " SET expires_at = ? WHERE id = ? AND status = 'ACTIVE' AND expires_at < ?")) {
                DatabaseService.bind(ps, newExpiry, next.listingId(), newExpiry);
                ps.executeUpdate();
            }
            return true;
        });
    }

    /**
     * Ends an auction that has bids: marks it sold to the highest bidder for the highest bid, but only while it is
     * still active and due. Completes with the final bid as stored (null when it was not due or no longer active).
     */
    public CompletableFuture<Bid> finishAuction(String listingId, long now, boolean sellerNotified,
                                                java.util.function.DoubleUnaryOperator taxOf) {
        return db.transactionAsync(c -> {
            Bid finalBid;
            try (PreparedStatement ps = c.prepareStatement("SELECT listing_id, bid, bidder, bidder_name, bids FROM "
                    + bidTable + " WHERE listing_id = ?")) {
                DatabaseService.bind(ps, listingId);
                try (ResultSet rs = ps.executeQuery()) {
                    finalBid = rs.next() ? mapBid(rs) : null;
                }
            }
            if (finalBid == null || !finalBid.hasBids()) {
                return null;
            }
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + table + " SET status = 'SOLD', buyer = ?, "
                    + "buyer_name = ?, closed_at = ?, claimed = 1, seller_notified = ?, tax = ?, price = ? "
                    + "WHERE id = ? AND status = 'ACTIVE' AND expires_at <= ?")) {
                DatabaseService.bind(ps, finalBid.bidder(), finalBid.bidderName(), now, sellerNotified ? 1 : 0,
                        taxOf.applyAsDouble(finalBid.amount()), finalBid.amount(), listingId, now);
                if (ps.executeUpdate() != 1) {
                    return null;
                }
            }
            return finalBid;
        });
    }

    /** Listings that still matter: active, unclaimed returns and sales the seller hasn't heard about. */
    public List<Listing> loadOpen() throws SQLException {
        List<Listing> raw = db.select("SELECT * FROM " + table
                + " WHERE status = 'ACTIVE' OR claimed = 0 OR seller_notified = 0 ORDER BY created_at", this::map);
        List<Listing> out = new ArrayList<>();
        for (Listing l : raw) {
            if (l != null) {
                out.add(l);
            }
        }
        return out;
    }

    /** Writes a listing as it is (used for flags that move no item or money, such as "seller notified"). */
    public CompletableFuture<Void> save(Listing l) {
        String sql = db.type().upsert(table, List.of("id"), COLUMNS);
        return db.updateAsync(sql, values(l)).thenApply(n -> null);
    }

    /** Inserts a new listing (or delivery) in its own transaction; fails if the id already exists. */
    public CompletableFuture<Void> insert(Listing l) {
        String sql = "INSERT INTO " + table + " (" + String.join(", ", COLUMNS) + ") VALUES ("
                + String.join(", ", COLUMNS.stream().map(c -> "?").toList()) + ")";
        return db.transactionAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                DatabaseService.bind(ps, values(l));
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** Marks an active listing as sold. False when it was no longer active (sold, cancelled or expired elsewhere). */
    public CompletableFuture<Boolean> markSold(Listing sold) {
        return conditional("UPDATE " + table + " SET status = 'SOLD', buyer = ?, buyer_name = ?, closed_at = ?, "
                        + "claimed = 1, seller_notified = ?, tax = ? WHERE id = ? AND status = 'ACTIVE'",
                sold.buyer(), sold.buyerName(), sold.closedAt(), sold.sellerNotified() ? 1 : 0, sold.tax(), sold.id());
    }

    /** Puts a sale back up for sale (only used when paying the seller failed right after the sale was recorded). */
    public CompletableFuture<Boolean> revertSale(Listing listing) {
        return conditional("UPDATE " + table + " SET status = 'ACTIVE', buyer = NULL, buyer_name = NULL, closed_at = 0, "
                + "claimed = 0, seller_notified = 1, tax = 0 WHERE id = ? AND status = 'SOLD'", listing.id());
    }

    /** Closes an active listing (expired, cancelled, removed). False when it was no longer active. */
    public CompletableFuture<Boolean> close(Listing closed) {
        return conditional("UPDATE " + table + " SET status = ?, closed_at = ?, claimed = 0, seller_notified = ?, "
                        + "removed_by = ? WHERE id = ? AND status = 'ACTIVE'",
                closed.status().name(), closed.closedAt(), closed.sellerNotified() ? 1 : 0, closed.removedBy(),
                closed.id());
    }

    /** Marks a returned item as collected. False when it was already collected. */
    public CompletableFuture<Boolean> markClaimed(Listing l) {
        return conditional("UPDATE " + table + " SET claimed = 1 WHERE id = ? AND claimed = 0", l.id());
    }

    private CompletableFuture<Boolean> conditional(String sql, Object... params) {
        return db.transactionAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                DatabaseService.bind(ps, params);
                return ps.executeUpdate() == 1;
            }
        });
    }

    /** A player's listings and purchases, newest first (deliveries left out). */
    public CompletableFuture<List<Listing>> history(UUID player, int limit) {
        return db.selectAsync("SELECT * FROM " + table + " WHERE status <> 'DELIVERY' AND (seller = ? OR buyer = ?) "
                + "ORDER BY " + ORDER_TIME + " DESC LIMIT " + Math.max(1, limit), this::map, player, player)
                .thenApply(ListingRepository::nonNull);
    }

    /** The latest sales on the server, newest first. */
    public CompletableFuture<List<Listing>> recentSales(int limit) {
        return db.selectAsync("SELECT * FROM " + table + " WHERE status = 'SOLD' ORDER BY closed_at DESC LIMIT "
                + Math.max(1, limit), this::map).thenApply(ListingRepository::nonNull);
    }

    private static List<Listing> nonNull(List<Listing> in) {
        return in.stream().filter(java.util.Objects::nonNull).toList();
    }

    private static Object[] values(Listing l) {
        return new Object[]{l.id(), l.seller(), l.sellerName(), ItemSerializer.toBase64(l.item()), l.price(),
                l.createdAt(), l.expiresAt(), l.status().name(), l.buyer(), l.buyerName(), l.closedAt(),
                l.claimed() ? 1 : 0, l.sellerNotified() ? 1 : 0, l.fee(), l.tax(), l.removedBy()};
    }

    private Listing map(ResultSet rs) throws SQLException {
        ItemStack item = ItemSerializer.fromBase64(rs.getString("item"));
        String id = rs.getString("id");
        if (item == null) {
            log.warning("Auction listing " + id + " has an unreadable item and is ignored.");
            return null;
        }
        String buyer = rs.getString("buyer");
        Listing.Status status;
        try {
            status = Listing.Status.valueOf(rs.getString("status"));
        } catch (IllegalArgumentException e) {
            log.warning("Auction listing " + id + " has an unknown status and is ignored.");
            return null;
        }
        return new Listing(id, UUID.fromString(rs.getString("seller")), rs.getString("seller_name"), item,
                rs.getDouble("price"), rs.getLong("created_at"), rs.getLong("expires_at"), status,
                buyer == null ? null : UUID.fromString(buyer), rs.getString("buyer_name"), rs.getLong("closed_at"),
                rs.getInt("claimed") != 0, rs.getInt("seller_notified") != 0, rs.getDouble("fee"),
                rs.getDouble("tax"), rs.getString("removed_by"));
    }
}
