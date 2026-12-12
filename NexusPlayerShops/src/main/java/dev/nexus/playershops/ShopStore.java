package dev.nexus.playershops;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import org.bukkit.inventory.ItemStack;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code psh_shops}, {@code psh_listings}, {@code psh_deliveries}, {@code psh_sales}. Writes take a Connection so they join a transaction. */
public final class ShopStore {

    public record Delivery(long id, UUID owner, ItemStack item, int amount, String reason) {
    }

    public record Shop(UUID owner, String ownerName, String name, boolean open, int listings) {
    }

    private final DatabaseService db;
    private final String shops;
    private final String listings;
    private final String deliveries;
    private final String sales;

    public ShopStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.shops = db.table("psh_shops");
        this.listings = db.table("psh_listings");
        this.deliveries = db.table("psh_deliveries");
        this.sales = db.table("psh_sales");
        db.migrate("playershops", List.of(Migration.of(1, "create player shop tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + shops + " (owner CHAR(36) NOT NULL PRIMARY KEY, owner_name VARCHAR(32) NOT NULL, name VARCHAR(32) NOT NULL, "
                        + "open_flag INT NOT NULL, created_at BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + listings + " (id " + d.type().autoIncrementPrimaryKey() + ", owner CHAR(36) NOT NULL, item TEXT NOT NULL, "
                        + "price BIGINT NOT NULL, stock INT NOT NULL, created_at BIGINT NOT NULL)",
                "CREATE INDEX " + d.table("idx_psh_listings_owner") + " ON " + listings + " (owner)",
                "CREATE TABLE IF NOT EXISTS " + deliveries + " (id " + d.type().autoIncrementPrimaryKey() + ", owner CHAR(36) NOT NULL, item TEXT NOT NULL, "
                        + "amount INT NOT NULL, reason VARCHAR(32) NOT NULL, created_at BIGINT NOT NULL)",
                "CREATE INDEX " + d.table("idx_psh_deliveries_owner") + " ON " + deliveries + " (owner)",
                "CREATE TABLE IF NOT EXISTS " + sales + " (id " + d.type().autoIncrementPrimaryKey() + ", seller CHAR(36) NOT NULL, buyer CHAR(36) NOT NULL, "
                        + "material VARCHAR(48) NOT NULL, qty INT NOT NULL, total BIGINT NOT NULL, tax BIGINT NOT NULL, at_ms BIGINT NOT NULL)"))));
    }

    static String encode(ItemStack one) {
        return Base64.getEncoder().encodeToString(one.asOne().serializeAsBytes());
    }

    static ItemStack decode(String text) {
        return ItemStack.deserializeBytes(Base64.getDecoder().decode(text));
    }

    // ---- shops ----

    public void ensureShop(Connection c, UUID owner, String ownerName, long now) throws SQLException {
        try (var st = c.prepareStatement("SELECT 1 FROM " + shops + " WHERE owner = ?")) {
            st.setString(1, owner.toString());
            try (var rs = st.executeQuery()) {
                if (rs.next()) {
                    return;
                }
            }
        }
        try (var st = c.prepareStatement("INSERT INTO " + shops + " (owner, owner_name, name, open_flag, created_at) VALUES (?,?,?,1,?)")) {
            st.setString(1, owner.toString());
            st.setString(2, ownerName);
            st.setString(3, ownerName + "'s shop");
            st.setLong(4, now);
            st.executeUpdate();
        }
    }

    public CompletableFuture<Void> rename(UUID owner, String name) {
        return db.updateAsync("UPDATE " + shops + " SET name = ? WHERE owner = ?", name, owner.toString()).thenApply(x -> null);
    }

    public CompletableFuture<Void> setOpen(UUID owner, boolean open) {
        return db.updateAsync("UPDATE " + shops + " SET open_flag = ? WHERE owner = ?", open ? 1 : 0, owner.toString()).thenApply(x -> null);
    }

    public CompletableFuture<List<Shop>> openShops() {
        return db.selectAsync("SELECT s.owner, s.owner_name, s.name, s.open_flag, (SELECT COUNT(*) FROM " + listings + " l WHERE l.owner = s.owner AND l.stock > 0) FROM "
                + shops + " s WHERE s.open_flag = 1 ORDER BY s.owner_name", rs -> new Shop(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getInt(4) == 1, rs.getInt(5)));
    }

    public CompletableFuture<Optional<Shop>> shop(UUID owner) {
        return db.selectOneAsync("SELECT owner, owner_name, name, open_flag, (SELECT COUNT(*) FROM " + listings + " l WHERE l.owner = " + shops + ".owner AND l.stock > 0) FROM "
                + shops + " WHERE owner = ?", rs -> new Shop(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getInt(4) == 1, rs.getInt(5)), owner.toString());
    }

    // ---- listings ----

    public CompletableFuture<Long> addListing(UUID owner, String ownerName, ItemStack one, long priceCents, int stock, long now) {
        return db.transactionAsync(c -> {
            ensureShop(c, owner, ownerName, now);
            try (var st = c.prepareStatement("INSERT INTO " + listings + " (owner, item, price, stock, created_at) VALUES (?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                st.setString(1, owner.toString());
                st.setString(2, encode(one));
                st.setLong(3, priceCents);
                st.setInt(4, stock);
                st.setLong(5, now);
                st.executeUpdate();
                try (var rs = st.getGeneratedKeys()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        });
    }

    public CompletableFuture<Integer> countListings(UUID owner) {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + listings + " WHERE owner = ?", rs -> rs.getInt(1), owner.toString()).thenApply(o -> o.orElse(0));
    }

    private Listing mapListing(ResultSet rs) throws SQLException {
        return new Listing(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), decode(rs.getString(4)), rs.getLong(5), rs.getInt(6), rs.getLong(7));
    }

    private static final String LISTING_COLUMNS = "l.id, l.owner, COALESCE(s.owner_name, ''), l.item, l.price, l.stock, l.created_at";

    public CompletableFuture<List<Listing>> listingsOf(UUID owner, boolean includeEmpty) {
        return db.selectAsync("SELECT " + LISTING_COLUMNS + " FROM " + listings + " l LEFT JOIN " + shops + " s ON s.owner = l.owner WHERE l.owner = ? "
                + (includeEmpty ? "" : "AND l.stock > 0 ") + "ORDER BY l.id", this::mapListing, owner.toString());
    }

    public CompletableFuture<Optional<Listing>> listing(long id) {
        return db.selectOneAsync("SELECT " + LISTING_COLUMNS + " FROM " + listings + " l LEFT JOIN " + shops + " s ON s.owner = l.owner WHERE l.id = ?", this::mapListing, id);
    }

    /** Takes pieces out of a listing only if enough are there and the price is the one the buyer saw. */
    public boolean reserve(Connection c, long id, int qty, long price) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + listings + " SET stock = stock - ? WHERE id = ? AND stock >= ? AND price = ?")) {
            st.setInt(1, qty);
            st.setLong(2, id);
            st.setInt(3, qty);
            st.setLong(4, price);
            return st.executeUpdate() == 1;
        }
    }

    public void restock(Connection c, long id, int qty) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + listings + " SET stock = stock + ? WHERE id = ?")) {
            st.setInt(1, qty);
            st.setLong(2, id);
            st.executeUpdate();
        }
    }

    public CompletableFuture<Boolean> addStock(long id, UUID owner, int qty) {
        return db.updateAsync("UPDATE " + listings + " SET stock = stock + ? WHERE id = ? AND owner = ?", qty, id, owner.toString()).thenApply(n -> n == 1);
    }

    public CompletableFuture<Boolean> setPrice(long id, UUID owner, long price) {
        return db.updateAsync("UPDATE " + listings + " SET price = ? WHERE id = ? AND owner = ?", price, id, owner.toString()).thenApply(n -> n == 1);
    }

    /** Moves up to {@code qty} pieces of the owner's listing into deliveries (all of them when qty is 0) and drops an emptied listing. Returns pieces moved. */
    public CompletableFuture<Integer> takeBack(long id, UUID owner, int qty, boolean removeWhenEmpty, long now) {
        return db.transactionAsync(c -> {
            String encoded;
            int stock;
            try (var st = c.prepareStatement("SELECT item, stock FROM " + listings + " WHERE id = ? AND owner = ?")) {
                st.setLong(1, id);
                st.setString(2, owner.toString());
                try (var rs = st.executeQuery()) {
                    if (!rs.next()) {
                        return 0;
                    }
                    encoded = rs.getString(1);
                    stock = rs.getInt(2);
                }
            }
            int n = qty <= 0 ? stock : Math.min(qty, stock);
            if (n > 0) {
                try (var st = c.prepareStatement("UPDATE " + listings + " SET stock = stock - ? WHERE id = ? AND stock >= ?")) {
                    st.setInt(1, n);
                    st.setLong(2, id);
                    st.setInt(3, n);
                    if (st.executeUpdate() != 1) {
                        return 0;
                    }
                }
                addDelivery(c, owner, encoded, n, "return", now);
            }
            if (removeWhenEmpty) {
                try (var st = c.prepareStatement("DELETE FROM " + listings + " WHERE id = ? AND stock = 0")) {
                    st.setLong(1, id);
                    st.executeUpdate();
                }
            }
            return n;
        });
    }

    // ---- deliveries ----

    public void addDelivery(Connection c, UUID owner, String encodedItem, int amount, String reason, long now) throws SQLException {
        try (var st = c.prepareStatement("INSERT INTO " + deliveries + " (owner, item, amount, reason, created_at) VALUES (?,?,?,?,?)")) {
            st.setString(1, owner.toString());
            st.setString(2, encodedItem);
            st.setInt(3, amount);
            st.setString(4, reason);
            st.setLong(5, now);
            st.executeUpdate();
        }
    }

    public String encodedItem(Connection c, long listingId) throws SQLException {
        try (var st = c.prepareStatement("SELECT item FROM " + listings + " WHERE id = ?")) {
            st.setLong(1, listingId);
            try (var rs = st.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    public void sale(Connection c, UUID seller, UUID buyer, String material, int qty, long total, long tax, long now) throws SQLException {
        try (var st = c.prepareStatement("INSERT INTO " + sales + " (seller, buyer, material, qty, total, tax, at_ms) VALUES (?,?,?,?,?,?,?)")) {
            st.setString(1, seller.toString());
            st.setString(2, buyer.toString());
            st.setString(3, material);
            st.setInt(4, qty);
            st.setLong(5, total);
            st.setLong(6, tax);
            st.setLong(7, now);
            st.executeUpdate();
        }
    }

    public CompletableFuture<List<Delivery>> deliveriesOf(UUID owner) {
        return db.selectAsync("SELECT id, owner, item, amount, reason FROM " + deliveries + " WHERE owner = ? ORDER BY id LIMIT 100",
                rs -> new Delivery(rs.getLong(1), UUID.fromString(rs.getString(2)), decode(rs.getString(3)), rs.getInt(4), rs.getString(5)), owner.toString());
    }

    /** Deletes (claims) a delivery row; true only for the caller that removed it. */
    public CompletableFuture<Boolean> claim(long id) {
        return db.updateAsync("DELETE FROM " + deliveries + " WHERE id = ?", id).thenApply(n -> n == 1);
    }

    /** Puts a claimed delivery back (inventory turned out to be full). */
    public CompletableFuture<Void> returnDelivery(UUID owner, ItemStack one, int amount, String reason) {
        return db.transactionAsync(c -> {
            addDelivery(c, owner, encode(one), amount, reason, System.currentTimeMillis());
            return (Void) null;
        });
    }

    public CompletableFuture<Integer> pendingDeliveries(UUID owner) {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + deliveries + " WHERE owner = ?", rs -> rs.getInt(1), owner.toString()).thenApply(o -> o.orElse(0));
    }

    // ---- totals (reconciliation) ----

    public long totalStock() throws SQLException {
        return db.selectOne("SELECT COALESCE(SUM(stock),0) FROM " + listings, rs -> rs.getLong(1)).orElse(0L);
    }

    public long salesCountUnchecked() {
        try {
            return salesCount();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public long salesCount() throws SQLException {
        return db.selectOne("SELECT COUNT(*) FROM " + sales, rs -> rs.getLong(1)).orElse(0L);
    }
}
