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
                        "CREATE INDEX " + d.table("auction_sold_idx") + " ON " + table + " (status, closed_at)"))));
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
