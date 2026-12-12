package dev.nexus.contracts;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import org.bukkit.inventory.ItemStack;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code ct_contracts} and {@code ct_deliveries}. State changes are guarded UPDATEs so two takers can never both win. */
public final class ContractStore {

    public record Delivery(long id, UUID owner, ItemStack item, int amount, String reason) {
    }

    private static final String COLS = "id, ref, type, creator, creator_name, target, target_name, item, amount, reward, state, taker, created_at, expires_at";

    private final DatabaseService db;
    private final String contracts;
    private final String deliveries;

    public ContractStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.contracts = db.table("ct_contracts");
        this.deliveries = db.table("ct_deliveries");
        db.migrate("contracts", List.of(Migration.of(1, "create contract tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + contracts + " (id " + d.type().autoIncrementPrimaryKey() + ", ref VARCHAR(40) NOT NULL, type VARCHAR(12) NOT NULL, "
                        + "creator CHAR(36) NOT NULL, creator_name VARCHAR(32) NOT NULL, target CHAR(36) NOT NULL, target_name VARCHAR(32) NOT NULL, item TEXT NOT NULL, "
                        + "amount INT NOT NULL, reward BIGINT NOT NULL, state VARCHAR(12) NOT NULL, taker CHAR(36) NOT NULL, created_at BIGINT NOT NULL, expires_at BIGINT NOT NULL)",
                "CREATE INDEX " + d.table("idx_ct_state") + " ON " + contracts + " (state)",
                "CREATE INDEX " + d.table("idx_ct_creator") + " ON " + contracts + " (creator)",
                "CREATE TABLE IF NOT EXISTS " + deliveries + " (id " + d.type().autoIncrementPrimaryKey() + ", owner CHAR(36) NOT NULL, item TEXT NOT NULL, "
                        + "amount INT NOT NULL, reason VARCHAR(32) NOT NULL, created_at BIGINT NOT NULL)",
                "CREATE INDEX " + d.table("idx_ct_deliveries_owner") + " ON " + deliveries + " (owner)"))));
    }

    static String encode(ItemStack one) {
        return one == null || one.getType().isAir() ? "" : Base64.getEncoder().encodeToString(one.asOne().serializeAsBytes());
    }

    static ItemStack decode(String text) {
        return text == null || text.isEmpty() ? null : ItemStack.deserializeBytes(Base64.getDecoder().decode(text));
    }

    private static final UUID NONE = new UUID(0, 0);

    private static Contract map(ResultSet rs) throws SQLException {
        UUID taker = UUID.fromString(rs.getString(12));
        UUID target = UUID.fromString(rs.getString(6));
        return new Contract(rs.getLong(1), rs.getString(2), Contract.Type.valueOf(rs.getString(3)), UUID.fromString(rs.getString(4)), rs.getString(5), target.equals(NONE) ? null : target,
                rs.getString(7), decode(rs.getString(8)), rs.getInt(9), rs.getLong(10), Contract.State.valueOf(rs.getString(11)), taker.equals(NONE) ? null : taker, rs.getLong(13), rs.getLong(14));
    }

    // ---- writes inside the journal transaction ----

    public void insertPending(Connection c, String ref, Contract.Type type, UUID creator, String creatorName, UUID target, String targetName, ItemStack item, int amount,
                              long reward, long now, long expiresAt) throws SQLException {
        try (var st = c.prepareStatement("INSERT INTO " + contracts + " (ref, type, creator, creator_name, target, target_name, item, amount, reward, state, taker, created_at, expires_at) "
                + "VALUES (?,?,?,?,?,?,?,?,?,'PENDING',?,?,?)")) {
            st.setString(1, ref);
            st.setString(2, type.name());
            st.setString(3, creator.toString());
            st.setString(4, creatorName);
            st.setString(5, (target == null ? NONE : target).toString());
            st.setString(6, targetName == null ? "" : targetName);
            st.setString(7, encode(item));
            st.setInt(8, amount);
            st.setLong(9, reward);
            st.setString(10, NONE.toString());
            st.setLong(11, now);
            st.setLong(12, expiresAt);
            st.executeUpdate();
        }
    }

    /** Guarded state change: true only if the contract was in {@code from}. */
    public boolean transition(Connection c, String ref, Contract.State from, Contract.State to, UUID taker) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + contracts + " SET state = ?, taker = ? WHERE ref = ? AND state = ?")) {
            st.setString(1, to.name());
            st.setString(2, (taker == null ? NONE : taker).toString());
            st.setString(3, ref);
            st.setString(4, from.name());
            return st.executeUpdate() == 1;
        }
    }

    public void delete(Connection c, String ref, Contract.State state) throws SQLException {
        try (var st = c.prepareStatement("DELETE FROM " + contracts + " WHERE ref = ? AND state = ?")) {
            st.setString(1, ref);
            st.setString(2, state.name());
            st.executeUpdate();
        }
    }

    public Contract byRef(Connection c, String ref) throws SQLException {
        try (var st = c.prepareStatement("SELECT " + COLS + " FROM " + contracts + " WHERE ref = ?")) {
            st.setString(1, ref);
            try (var rs = st.executeQuery()) {
                return rs.next() ? map(rs) : null;
            }
        }
    }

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

    // ---- reads ----

    public CompletableFuture<Optional<Contract>> contract(long id) {
        return db.selectOneAsync("SELECT " + COLS + " FROM " + contracts + " WHERE id = ?", ContractStore::map, id);
    }

    public CompletableFuture<List<Contract>> open(int limit) {
        return db.selectAsync("SELECT " + COLS + " FROM " + contracts + " WHERE state = 'OPEN' ORDER BY reward DESC, id LIMIT " + limit, ContractStore::map);
    }

    public CompletableFuture<List<Contract>> activeOf(UUID creator) {
        return db.selectAsync("SELECT " + COLS + " FROM " + contracts + " WHERE creator = ? AND state IN ('OPEN','PENDING') ORDER BY id", ContractStore::map, creator.toString());
    }

    public CompletableFuture<List<Contract>> openBountiesOn(UUID target) {
        return db.selectAsync("SELECT " + COLS + " FROM " + contracts + " WHERE type = 'BOUNTY' AND state = 'OPEN' AND target = ? ORDER BY id", ContractStore::map, target.toString());
    }

    public List<Contract> expired(long now) throws SQLException {
        return db.select("SELECT " + COLS + " FROM " + contracts + " WHERE state = 'OPEN' AND expires_at < ? ORDER BY id LIMIT 100", ContractStore::map, now);
    }

    public CompletableFuture<Integer> countActive(UUID creator) {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + contracts + " WHERE creator = ? AND state IN ('OPEN','PENDING')", rs -> rs.getInt(1), creator.toString()).thenApply(o -> o.orElse(0));
    }

    /** Money the escrow account must hold: every OPEN contract's reward. */
    public long escrowedBlocking() throws SQLException {
        return db.selectOne("SELECT COALESCE(SUM(reward),0) FROM " + contracts + " WHERE state = 'OPEN'", rs -> rs.getLong(1)).orElse(0L);
    }

    public CompletableFuture<List<Delivery>> deliveriesOf(UUID owner) {
        return db.selectAsync("SELECT id, owner, item, amount, reason FROM " + deliveries + " WHERE owner = ? ORDER BY id LIMIT 100",
                rs -> new Delivery(rs.getLong(1), UUID.fromString(rs.getString(2)), decode(rs.getString(3)), rs.getInt(4), rs.getString(5)), owner.toString());
    }

    public CompletableFuture<Boolean> claim(long id) {
        return db.updateAsync("DELETE FROM " + deliveries + " WHERE id = ?", id).thenApply(n -> n == 1);
    }

    public CompletableFuture<Void> returnDelivery(UUID owner, ItemStack one, int amount, String reason) {
        return db.transactionAsync(c -> {
            addDelivery(c, owner, encode(one), amount, reason, System.currentTimeMillis());
            return (Void) null;
        });
    }

    public CompletableFuture<Integer> pendingDeliveries(UUID owner) {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + deliveries + " WHERE owner = ?", rs -> rs.getInt(1), owner.toString()).thenApply(o -> o.orElse(0));
    }
}
