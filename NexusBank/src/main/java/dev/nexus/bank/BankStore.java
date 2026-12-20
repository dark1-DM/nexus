package dev.nexus.bank;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code bank_accounts} (balance in cents) and {@code bank_entries} (history). Writes take a Connection so they join a transaction. */
public final class BankStore {

    public record Entry(long id, UUID owner, String kind, long cents, long balanceAfter, String other, String note, long at) {
    }

    private final DatabaseService db;
    private final String accounts;
    private final String entries;

    public BankStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.accounts = db.table("bank_accounts");
        this.entries = db.table("bank_entries");
        db.migrate("bank", List.of(Migration.of(1, "create bank tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + accounts + " (uuid CHAR(36) NOT NULL PRIMARY KEY, balance BIGINT NOT NULL, created_at BIGINT NOT NULL, "
                        + "updated_at BIGINT NOT NULL, last_interest_day BIGINT NOT NULL DEFAULT 0)",
                "CREATE TABLE IF NOT EXISTS " + entries + " (id " + d.type().autoIncrementPrimaryKey() + ", owner CHAR(36) NOT NULL, kind VARCHAR(16) NOT NULL, "
                        + "cents BIGINT NOT NULL, balance_after BIGINT NOT NULL, other VARCHAR(48) NOT NULL, note VARCHAR(96) NOT NULL, at_ms BIGINT NOT NULL)",
                "CREATE INDEX " + d.table("idx_bank_entries_owner") + " ON " + entries + " (owner, id)")),
                Migration.of(2, "reserved headroom for deposits in flight", db, d -> List.of(
                        "ALTER TABLE " + accounts + " ADD COLUMN reserved BIGINT NOT NULL DEFAULT 0"))));
    }

    // ---- inside a transaction ----

    public void add(Connection c, UUID id, long delta, long now) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + accounts + " SET balance = balance + ?, updated_at = ? WHERE uuid = ?")) {
            st.setLong(1, delta);
            st.setLong(2, now);
            st.setString(3, id.toString());
            if (st.executeUpdate() == 1) {
                return;
            }
        }
        try (var st = c.prepareStatement("INSERT INTO " + accounts + " (uuid, balance, created_at, updated_at) VALUES (?,?,?,?)")) {
            st.setString(1, id.toString());
            st.setLong(2, delta);
            st.setLong(3, now);
            st.setLong(4, now);
            st.executeUpdate();
        }
    }

    /**
     * Adds {@code cents} to an account unless that would take it (balance plus money reserved by deposits in flight) over {@code cap}.
     * The limit is part of the UPDATE's WHERE clause, so two transfers arriving at the same moment cannot both pass a check that
     * only one of them satisfies. {@code cap <= 0} means no limit. False when the limit would be exceeded; nothing is written then.
     */
    public boolean credit(Connection c, UUID id, long cents, long cap, long now) throws SQLException {
        if (creditExisting(c, id, cents, cap, now)) {
            return true;
        }
        if (exists(c, id) || (cap > 0 && cents > cap)) {
            return false;
        }
        try (var st = c.prepareStatement("INSERT INTO " + accounts + " (uuid, balance, created_at, updated_at) VALUES (?,?,?,?)")) {
            st.setString(1, id.toString());
            st.setLong(2, cents);
            st.setLong(3, now);
            st.setLong(4, now);
            st.executeUpdate();
            return true;
        } catch (SQLException duplicate) {
            // somebody created the row between our check and the insert: the guarded update decides now
            return creditExisting(c, id, cents, cap, now);
        }
    }

    private boolean creditExisting(Connection c, UUID id, long cents, long cap, long now) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + accounts + " SET balance = balance + ?, updated_at = ? WHERE uuid = ? AND (? <= 0 OR balance + reserved + ? <= ?)")) {
            st.setLong(1, cents);
            st.setLong(2, now);
            st.setString(3, id.toString());
            st.setLong(4, cap);
            st.setLong(5, cents);
            st.setLong(6, cap);
            return st.executeUpdate() == 1;
        }
    }

    private boolean exists(Connection c, UUID id) throws SQLException {
        try (var st = c.prepareStatement("SELECT 1 FROM " + accounts + " WHERE uuid = ?")) {
            st.setString(1, id.toString());
            try (var rs = st.executeQuery()) {
                return rs.next();
            }
        }
    }

    /**
     * Sets aside room for a deposit whose money is about to move (same guarded check as {@link #credit}). The reserved cents count
     * against the limit but cannot be spent. False when there is no room.
     */
    public boolean reserve(Connection c, UUID id, long cents, long cap, long now) throws SQLException {
        if (!exists(c, id)) {
            try (var st = c.prepareStatement("INSERT INTO " + accounts + " (uuid, balance, created_at, updated_at) VALUES (?,0,?,?)")) {
                st.setString(1, id.toString());
                st.setLong(2, now);
                st.setLong(3, now);
                st.executeUpdate();
            } catch (SQLException duplicate) {
                // created by someone else in the meantime: fine
            }
        }
        try (var st = c.prepareStatement("UPDATE " + accounts + " SET reserved = reserved + ?, updated_at = ? WHERE uuid = ? AND (? <= 0 OR balance + reserved + ? <= ?)")) {
            st.setLong(1, cents);
            st.setLong(2, now);
            st.setString(3, id.toString());
            st.setLong(4, cap);
            st.setLong(5, cents);
            st.setLong(6, cap);
            return st.executeUpdate() == 1;
        }
    }

    /** The deposit's money arrived: the reservation becomes balance. */
    public void settleReservation(Connection c, UUID id, long cents, long now) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + accounts + " SET balance = balance + ?, reserved = CASE WHEN reserved >= ? THEN reserved - ? ELSE 0 END, updated_at = ? WHERE uuid = ?")) {
            st.setLong(1, cents);
            st.setLong(2, cents);
            st.setLong(3, cents);
            st.setLong(4, now);
            st.setString(5, id.toString());
            if (st.executeUpdate() == 1) {
                return;
            }
        }
        // an intent opened by the version before reservations existed has no account row to settle: create it like a plain credit
        add(c, id, cents, now);
    }

    /** The deposit did not happen: give the room back. */
    public void releaseReservation(Connection c, UUID id, long cents) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + accounts + " SET reserved = CASE WHEN reserved >= ? THEN reserved - ? ELSE 0 END WHERE uuid = ?")) {
            st.setLong(1, cents);
            st.setLong(2, cents);
            st.setString(3, id.toString());
            st.executeUpdate();
        }
    }

    /** Takes {@code cents} off the balance only if there is enough. */
    public boolean debit(Connection c, UUID id, long cents, long now) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + accounts + " SET balance = balance - ?, updated_at = ? WHERE uuid = ? AND balance >= ?")) {
            st.setLong(1, cents);
            st.setLong(2, now);
            st.setString(3, id.toString());
            st.setLong(4, cents);
            return st.executeUpdate() == 1;
        }
    }

    public long balance(Connection c, UUID id) throws SQLException {
        try (var st = c.prepareStatement("SELECT balance FROM " + accounts + " WHERE uuid = ?")) {
            st.setString(1, id.toString());
            try (var rs = st.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        }
    }

    public void entry(Connection c, UUID owner, String kind, long cents, String other, String note, long now) throws SQLException {
        long after = balance(c, owner);
        try (var st = c.prepareStatement("INSERT INTO " + entries + " (owner, kind, cents, balance_after, other, note, at_ms) VALUES (?,?,?,?,?,?,?)")) {
            st.setString(1, owner.toString());
            st.setString(2, kind);
            st.setLong(3, cents);
            st.setLong(4, after);
            st.setString(5, clip(other, 48));
            st.setString(6, clip(note, 96));
            st.setLong(7, now);
            st.executeUpdate();
        }
    }

    /** Claims the interest day for an account: true only if it was not paid for that day yet. */
    public boolean claimInterestDay(Connection c, UUID id, long day) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + accounts + " SET last_interest_day = ? WHERE uuid = ? AND last_interest_day < ?")) {
            st.setLong(1, day);
            st.setString(2, id.toString());
            st.setLong(3, day);
            return st.executeUpdate() == 1;
        }
    }

    public void resetInterestDay(Connection c, UUID id, long day) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + accounts + " SET last_interest_day = ? WHERE uuid = ?")) {
            st.setLong(1, day);
            st.setString(2, id.toString());
            st.executeUpdate();
        }
    }

    /** Why a transfer did not happen. Thrown inside the transaction so that everything it wrote is rolled back. */
    public static final class Refused extends RuntimeException {
        private final boolean cap;

        Refused(boolean cap) {
            super(cap ? "the receiver's balance limit would be exceeded" : "not enough money in the sending account", null, false, false);
            this.cap = cap;
        }

        /** True when the receiver's limit stopped it, false when the sender lacked the money. */
        public boolean cap() {
            return cap;
        }
    }

    /**
     * Moves cents between two accounts in one transaction. The sender's funds and the receiver's limit are both checked by
     * guarded UPDATEs inside that transaction. Completes exceptionally with {@link Refused} when either check fails.
     */
    public CompletableFuture<Boolean> transfer(UUID from, UUID to, long cents, long cap, String fromName, String toName, long now) {
        return transfer(from, to, cents, cap, fromName, toName, now, null);
    }

    /**
     * Like {@link #transfer(UUID, UUID, long, long, String, String, long)} with extra rows written in the same transaction (for example a
     * payroll row that must exist exactly when the money moved). If {@code also} throws, nothing is moved.
     */
    public CompletableFuture<Boolean> transfer(UUID from, UUID to, long cents, long cap, String fromName, String toName, long now,
                                               dev.nexus.core.database.SqlConsumer<Connection> also) {
        return db.transactionAsync(c -> {
            if (!debit(c, from, cents, now)) {
                throw new Refused(false);
            }
            if (!credit(c, to, cents, cap, now)) {
                throw new Refused(true);
            }
            entry(c, from, "SEND", -cents, toName, "", now);
            entry(c, to, "RECEIVE", cents, fromName, "", now);
            if (also != null) {
                also.accept(c);
            }
            return true;
        });
    }

    // ---- reading ----

    public CompletableFuture<Long> balance(UUID id) {
        return db.selectOneAsync("SELECT balance FROM " + accounts + " WHERE uuid = ?", rs -> rs.getLong(1), id.toString()).thenApply(o -> o.orElse(0L));
    }

    public long sumBlocking() throws SQLException {
        return db.selectOne("SELECT COALESCE(SUM(balance),0) FROM " + accounts, rs -> rs.getLong(1)).orElse(0L);
    }

    public CompletableFuture<List<Entry>> history(UUID id, int offset, int limit) {
        return db.selectAsync("SELECT id, owner, kind, cents, balance_after, other, note, at_ms FROM " + entries + " WHERE owner = ? ORDER BY id DESC LIMIT ? OFFSET ?",
                rs -> new Entry(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getLong(4), rs.getLong(5), rs.getString(6), rs.getString(7), rs.getLong(8)),
                id.toString(), limit, offset);
    }

    public CompletableFuture<List<UUID>> interestCandidates(long minBalance, long day) {
        return db.selectAsync("SELECT uuid FROM " + accounts + " WHERE balance >= ? AND last_interest_day < ?", rs -> UUID.fromString(rs.getString(1)), minBalance, day);
    }

    public long interestPaidOn(long fromMs, long toMs) throws SQLException {
        return db.selectOne("SELECT COALESCE(SUM(cents),0) FROM " + entries + " WHERE kind = 'INTEREST' AND at_ms >= ? AND at_ms < ?", rs -> rs.getLong(1), fromMs, toMs).orElse(0L);
    }

    public CompletableFuture<Integer> purgeOlderThan(long cutoff) {
        return db.updateAsync("DELETE FROM " + entries + " WHERE at_ms < ?", cutoff);
    }

    private static String clip(String s, int max) {
        String v = s == null ? "" : s;
        return v.length() <= max ? v : v.substring(0, max);
    }
}
