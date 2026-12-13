package dev.nexus.trade;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The persistent side of a trade: one row per trade that reached the point of moving anything, kept in {@code trade_escrow}.
 * The row is the single source of truth after a crash. It records which half of each trade (money, the items of each side)
 * has been moved, so recovery can finish or undo exactly the steps that are still open.
 * <p>
 * Every change is a conditional UPDATE (the row has to be in the state the caller expects), so two servers or a retry
 * can never apply a step twice.
 */
final class TradeEscrowStore {

    /** What a row can be in. SETTLING means the outcome is decided and only delivery is left. */
    enum State { PENDING, ESCROWED, SETTLING, DONE }

    /** COMPLETE: the players get what the other offered. REFUND: everybody gets their own back. */
    enum Outcome { NONE, COMPLETE, REFUND }

    /** One side's offered items: where they are and how they travelled. */
    enum Take { NONE, TAKING, TAKEN }

    enum Delivery { NONE, DELIVERING, DONE }

    static final long LEASE_MS = 60_000L;

    record Row(long id, String ref, State state, Outcome outcome,
               UUID aId, String aName, UUID bId, String bName,
               double aMoney, double bMoney, double aHold, double bHold, double aNet, double bNet,
               boolean moneyHeld, boolean moneyDone,
               String aItems, String bItems,
               Take aTake, Take bTake, String aTakeBefore, String bTakeBefore,
               Delivery aDelivery, Delivery bDelivery, String aDeliveryBefore, String bDeliveryBefore,
               String owner, long leaseUntil, long createdAt) {

        UUID player(boolean a) {
            return a ? aId : bId;
        }

        String name(boolean a) {
            return a ? aName : bName;
        }

        String items(boolean a) {
            return a ? aItems : bItems;
        }

        Take take(boolean a) {
            return a ? aTake : bTake;
        }

        Delivery delivery(boolean a) {
            return a ? aDelivery : bDelivery;
        }
    }

    private static final String COLUMNS = "id, ref, state, outcome, a_id, a_name, b_id, b_name, a_money, b_money, a_hold, b_hold, a_net, b_net, "
            + "money_held, money_done, a_items, b_items, a_take, b_take, a_take_before, b_take_before, a_deliv, b_deliv, a_deliv_before, b_deliv_before, "
            + "owner, lease_until, created_at";

    private final DatabaseService db;
    private final String table;
    private final java.util.function.LongSupplier clock;

    TradeEscrowStore(DatabaseService db, java.util.function.LongSupplier clock) throws SQLException {
        this.db = db;
        this.clock = clock;
        this.table = db.table("trade_escrow");
        db.migrate("trade-escrow", List.of(Migration.of(1, "create trade escrow", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "id " + d.type().autoIncrementPrimaryKey() + ", ref VARCHAR(32) NOT NULL, state VARCHAR(12) NOT NULL, outcome VARCHAR(10) NOT NULL DEFAULT 'NONE', "
                        + "a_id CHAR(36) NOT NULL, a_name VARCHAR(32) NOT NULL, b_id CHAR(36) NOT NULL, b_name VARCHAR(32) NOT NULL, "
                        + "a_money DOUBLE NOT NULL, b_money DOUBLE NOT NULL, a_hold DOUBLE NOT NULL, b_hold DOUBLE NOT NULL, a_net DOUBLE NOT NULL, b_net DOUBLE NOT NULL, "
                        + "money_held INT NOT NULL DEFAULT 0, money_done INT NOT NULL DEFAULT 0, "
                        + "a_items TEXT NOT NULL, b_items TEXT NOT NULL, "
                        + "a_take VARCHAR(10) NOT NULL, b_take VARCHAR(10) NOT NULL, a_take_before VARCHAR(400) NOT NULL DEFAULT '', b_take_before VARCHAR(400) NOT NULL DEFAULT '', "
                        + "a_deliv VARCHAR(12) NOT NULL, b_deliv VARCHAR(12) NOT NULL, a_deliv_before VARCHAR(400) NOT NULL DEFAULT '', b_deliv_before VARCHAR(400) NOT NULL DEFAULT '', "
                        + "owner VARCHAR(40) NOT NULL DEFAULT '', lease_until BIGINT NOT NULL DEFAULT 0, created_at BIGINT NOT NULL, updated_at BIGINT NOT NULL)",
                "CREATE UNIQUE INDEX " + d.table("idx_trade_escrow_ref") + " ON " + table + " (ref)",
                "CREATE INDEX " + d.table("idx_trade_escrow_state") + " ON " + table + " (state)"))));
    }

    String table() {
        return table;
    }

    // ------------------------------------------------------------------ item encoding

    static String encode(List<ItemStack> items) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("items", items);
        return yaml.saveToString();
    }

    @SuppressWarnings("unchecked")
    static List<ItemStack> decode(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.loadFromString(text);
        } catch (org.bukkit.configuration.InvalidConfigurationException e) {
            throw new IllegalStateException("the stored trade items cannot be read", e);
        }
        List<ItemStack> out = new ArrayList<>();
        for (Object o : yaml.getList("items", List.of())) {
            if (o instanceof ItemStack stack) {
                out.add(stack);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ rows

    private Row map(java.sql.ResultSet rs) throws SQLException {
        return new Row(rs.getLong("id"), rs.getString("ref"), State.valueOf(rs.getString("state")), Outcome.valueOf(rs.getString("outcome")),
                UUID.fromString(rs.getString("a_id")), rs.getString("a_name"), UUID.fromString(rs.getString("b_id")), rs.getString("b_name"),
                rs.getDouble("a_money"), rs.getDouble("b_money"), rs.getDouble("a_hold"), rs.getDouble("b_hold"), rs.getDouble("a_net"), rs.getDouble("b_net"),
                rs.getInt("money_held") == 1, rs.getInt("money_done") == 1,
                rs.getString("a_items"), rs.getString("b_items"),
                Take.valueOf(rs.getString("a_take")), Take.valueOf(rs.getString("b_take")), rs.getString("a_take_before"), rs.getString("b_take_before"),
                Delivery.valueOf(rs.getString("a_deliv")), Delivery.valueOf(rs.getString("b_deliv")), rs.getString("a_deliv_before"), rs.getString("b_deliv_before"),
                rs.getString("owner"), rs.getLong("lease_until"), rs.getLong("created_at"));
    }

    java.util.Optional<Row> find(String ref) throws SQLException {
        return db.selectOne("SELECT " + COLUMNS + " FROM " + table + " WHERE ref = ?", this::map, ref);
    }

    /** Rows that are not finished yet. */
    List<Row> unfinished() throws SQLException {
        return db.select("SELECT " + COLUMNS + " FROM " + table + " WHERE state <> 'DONE' ORDER BY id", this::map);
    }

    List<Row> unfinishedFor(UUID player) throws SQLException {
        return db.select("SELECT " + COLUMNS + " FROM " + table + " WHERE state <> 'DONE' AND (a_id = ? OR b_id = ?) ORDER BY id", this::map,
                player.toString(), player.toString());
    }

    int countByState(State state) throws SQLException {
        return db.selectOne("SELECT COUNT(*) FROM " + table + " WHERE state = ?", rs -> rs.getInt(1), state.name()).orElse(0);
    }

    /** Writes the row before anything is moved. {@code owner} holds the lease for {@link #LEASE_MS}. */
    void insert(String ref, String owner, UUID aId, String aName, UUID bId, String bName, double aMoney, double bMoney, double aHold, double bHold,
                double aNet, double bNet, String aItems, String bItems, boolean aHasItems, boolean bHasItems, String aBefore, String bBefore) throws SQLException {
        long now = clock.getAsLong();
        db.update("INSERT INTO " + table + " (ref, state, outcome, a_id, a_name, b_id, b_name, a_money, b_money, a_hold, b_hold, a_net, b_net, a_items, b_items, "
                        + "a_take, b_take, a_take_before, b_take_before, a_deliv, b_deliv, owner, lease_until, created_at, updated_at) "
                        + "VALUES (?,'PENDING','NONE',?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'NONE','NONE',?,?,?,?)",
                ref, aId.toString(), aName, bId.toString(), bName, aMoney, bMoney, aHold, bHold, aNet, bNet, aItems, bItems,
                (aHasItems ? Take.TAKING : Take.NONE).name(), (bHasItems ? Take.TAKING : Take.NONE).name(), aBefore, bBefore,
                owner, now + LEASE_MS, now, now);
        // an empty side has nothing to deliver
        db.update("UPDATE " + table + " SET a_deliv = CASE WHEN a_take = 'NONE' THEN 'DONE' ELSE 'NONE' END, "
                + "b_deliv = CASE WHEN b_take = 'NONE' THEN 'DONE' ELSE 'NONE' END WHERE ref = ?", ref);
    }

    private boolean step(String set, String where, Object... params) {
        try {
            return db.update("UPDATE " + table + " SET " + set + ", updated_at = " + clock.getAsLong() + " WHERE " + where, params) == 1;
        } catch (SQLException e) {
            throw new IllegalStateException("trade escrow update failed: " + e.getMessage(), e);
        }
    }

    /** Takes the row for this server when nobody holds a live lease on it (a crashed server, or ourselves earlier). */
    boolean claim(String ref, String owner) {
        long now = clock.getAsLong();
        return step("owner = ?, lease_until = ?", "ref = ? AND state <> 'DONE' AND (lease_until <= " + now + " OR owner = ?)", owner, now + LEASE_MS, ref, owner);
    }

    /** Gives up our lease so that any server can continue a row that is waiting for a player. */
    void release(String ref, String owner) {
        step("lease_until = 0", "ref = ? AND owner = ?", ref, owner);
    }

    boolean markItemsTaken(String ref, boolean a) {
        return step((a ? "a_take" : "b_take") + " = 'TAKEN'", "ref = ? AND " + (a ? "a_take" : "b_take") + " = 'TAKING'", ref);
    }

    /** Every side with items is in escrow, money is held: the row may now be decided. */
    boolean escrowed(String ref) {
        return step("state = 'ESCROWED'", "ref = ? AND state = 'PENDING'", ref);
    }

    /** Decides the outcome once. A second call with a different outcome does nothing. */
    boolean decide(String ref, Outcome outcome) {
        return step("state = 'SETTLING', outcome = '" + outcome.name() + "'", "ref = ? AND state IN ('PENDING','ESCROWED') AND outcome = 'NONE'", ref);
    }

    /** The payout of a trade failed before any money moved: pay everybody back instead. */
    boolean switchToRefund(String ref) {
        return step("outcome = 'REFUND'", "ref = ? AND state = 'SETTLING' AND outcome = 'COMPLETE' AND money_done = 0", ref);
    }

    /** Used inside the journal's commit transaction. */
    static void markHeld(Connection c, String table, String ref) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + table + " SET money_held = 1 WHERE ref = ?")) {
            st.setString(1, ref);
            st.executeUpdate();
        }
    }

    static void markMoneyDone(Connection c, String table, String ref) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + table + " SET money_done = 1 WHERE ref = ?")) {
            st.setString(1, ref);
            st.executeUpdate();
        }
    }

    /** Guard for the settlement journal entry: only one caller can pass while the money is still open. */
    static boolean settleGuard(Connection c, String table, String ref) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + table + " SET updated_at = updated_at WHERE ref = ? AND state = 'SETTLING' AND money_done = 0")) {
            st.setString(1, ref);
            return st.executeUpdate() == 1;
        }
    }

    boolean noMoneyToMove(String ref) {
        return step("money_done = 1", "ref = ? AND money_done = 0", ref);
    }

    boolean resolveTake(String ref, boolean a, Take to) {
        return step((a ? "a_take" : "b_take") + " = '" + to.name() + "'", "ref = ? AND " + (a ? "a_take" : "b_take") + " = 'TAKING'", ref);
    }

    /** Nothing to deliver for this side (its items never left the inventory). */
    boolean skipDelivery(String ref, boolean a) {
        return step((a ? "a_deliv" : "b_deliv") + " = 'DONE'", "ref = ? AND " + (a ? "a_deliv" : "b_deliv") + " <> 'DONE'", ref);
    }

    /** Written before the items are given, with the receiver's counts at that moment. */
    boolean startDelivery(String ref, boolean a, String before) {
        String col = a ? "a_deliv" : "b_deliv";
        return step(col + " = 'DELIVERING', " + col + "_before = ?", "ref = ? AND " + col + " <> 'DONE'", before, ref);
    }

    boolean finishDelivery(String ref, boolean a) {
        return skipDelivery(ref, a);
    }

    /**
     * The last step: marks the row done and, in the same transaction, runs {@code extra} (the trade log row), so a trade is
     * logged exactly when it is done.
     */
    boolean finish(String ref, SqlStep extra) throws SQLException {
        return db.transaction(c -> {
            try (var st = c.prepareStatement("UPDATE " + table + " SET state = 'DONE', lease_until = 0, updated_at = ? WHERE ref = ? AND state = 'SETTLING' "
                    + "AND money_done = 1 AND a_deliv = 'DONE' AND b_deliv = 'DONE'")) {
                st.setLong(1, clock.getAsLong());
                st.setString(2, ref);
                if (st.executeUpdate() != 1) {
                    return false;
                }
            }
            if (extra != null) {
                extra.run(c);
            }
            return true;
        });
    }

    @FunctionalInterface
    interface SqlStep {
        void run(Connection c) throws SQLException;
    }
}
