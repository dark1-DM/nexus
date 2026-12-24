package dev.nexus.economy;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code <prefix>economy_accounts} and {@code <prefix>economy_transactions}. */
public final class AccountRepository {

    private static final List<String> ACCOUNT_COLUMNS = List.of("uuid", "name", "balance", "created_at", "updated_at");

    private final DatabaseService db;
    private final String accounts;
    private final String transactions;

    public AccountRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.accounts = db.table("economy_accounts");
        this.transactions = db.table("economy_transactions");
        db.migrate("economy", List.of(
                Migration.of(1, "create account and transaction tables", db, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + accounts + " ("
                                + "uuid CHAR(36) NOT NULL PRIMARY KEY, "
                                + "name VARCHAR(16) NOT NULL, "
                                + "balance BIGINT NOT NULL, "
                                + "created_at BIGINT NOT NULL, "
                                + "updated_at BIGINT NOT NULL)",
                        "CREATE INDEX " + d.table("economy_accounts_balance_idx") + " ON " + accounts + " (balance)",
                        "CREATE TABLE IF NOT EXISTS " + transactions + " ("
                                + "id " + d.type().autoIncrementPrimaryKey() + ", "
                                + "created_at BIGINT NOT NULL, "
                                + "account CHAR(36) NOT NULL, "
                                + "account_name VARCHAR(16) NOT NULL, "
                                + "type VARCHAR(16) NOT NULL, "
                                + "amount BIGINT NOT NULL, "
                                + "balance_after BIGINT NOT NULL, "
                                + "other CHAR(36) NULL, "
                                + "other_name VARCHAR(16) NULL, "
                                + "actor VARCHAR(32) NULL, "
                                + "source VARCHAR(48) NULL, "
                                + "note VARCHAR(128) NULL)",
                        "CREATE INDEX " + d.table("economy_tx_account_idx") + " ON " + transactions + " (account, id)",
                        "CREATE INDEX " + d.table("economy_tx_time_idx") + " ON " + transactions + " (created_at)"))));
    }

    /** All accounts, read once on enable before players can join. */
    public List<Account> loadAll() throws SQLException {
        return db.select("SELECT * FROM " + accounts, rs -> new Account(UUID.fromString(rs.getString("uuid")),
                rs.getString("name"), rs.getLong("balance"), rs.getLong("created_at"), rs.getLong("updated_at")));
    }

    /** Accounts in the table and the sum of their balances. */
    public record Totals(long count, long sum) {
    }

    private Account mapAccount(ResultSet rs) throws SQLException {
        return new Account(UUID.fromString(rs.getString("uuid")), rs.getString("name"), rs.getLong("balance"),
                rs.getLong("created_at"), rs.getLong("updated_at"));
    }

    /** One stored account, or null (blocking primary-key read; lazy mode). */
    public Account loadOne(UUID uuid) throws SQLException {
        List<Account> list = db.select("SELECT * FROM " + accounts + " WHERE uuid = ?", this::mapAccount, uuid.toString());
        return list.isEmpty() ? null : list.getFirst();
    }

    /** The stored account with this name (case-insensitive), or null. */
    public Account findByName(String name) throws SQLException {
        List<Account> list = db.select("SELECT * FROM " + accounts + " WHERE LOWER(name) = ? ORDER BY updated_at DESC",
                this::mapAccount, name.toLowerCase(java.util.Locale.ROOT));
        return list.isEmpty() ? null : list.getFirst();
    }

    /** The richest stored accounts. */
    public List<Account> loadTop(int limit) throws SQLException {
        return db.select("SELECT * FROM " + accounts + " ORDER BY balance DESC LIMIT " + Math.max(1, limit),
                this::mapAccount);
    }

    public Totals totals() throws SQLException {
        List<Totals> t = db.select("SELECT COUNT(*) AS n, COALESCE(SUM(balance), 0) AS total FROM " + accounts,
                rs -> new Totals(rs.getLong("n"), rs.getLong("total")));
        return t.isEmpty() ? new Totals(0, 0) : t.getFirst();
    }

    /** Number of stored accounts (decides whether lazy loading is used). */
    public long count() throws SQLException {
        return totals().count();
    }

    /** Writes balances and history rows in one transaction (blocking; called off the main thread or on shutdown). */
    public void write(Collection<Account> changed, Collection<Transaction> rows) throws SQLException {
        if (changed.isEmpty() && rows.isEmpty()) {
            return;
        }
        String upsert = db.type().upsert(accounts, List.of("uuid"), ACCOUNT_COLUMNS);
        String insert = "INSERT INTO " + transactions + " (created_at, account, account_name, type, amount, balance_after, "
                + "other, other_name, actor, source, note) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        db.transaction((Connection c) -> {
            try (PreparedStatement ps = c.prepareStatement(upsert)) {
                for (Account a : changed) {
                    DatabaseService.bind(ps, a.uuid().toString(), a.name(), a.balance(), a.createdAt(), a.updatedAt());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            try (PreparedStatement ps = c.prepareStatement(insert)) {
                for (Transaction t : rows) {
                    DatabaseService.bind(ps, t.time(), t.account().toString(), clip(t.accountName(), 16), t.type().name(),
                            t.amount(), t.balanceAfter(), t.other() == null ? null : t.other().toString(),
                            clip(t.otherName(), 16), clip(t.actor(), 32), clip(t.source(), 48), clip(t.note(), 128));
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return null;
        });
    }

    /**
     * Shared mode: writes each account's unsaved change as an addition ({@code balance = balance + change}) so servers that share
     * the database never overwrite each other, and returns the balance now stored for every account. Absolute sets replace the balance.
     */
    public java.util.Map<UUID, Long> writeShared(Collection<Account> changed, Collection<Transaction> rows) throws SQLException {
        String upsert = db.type().upsert(accounts, List.of("uuid"), ACCOUNT_COLUMNS);
        String add = "UPDATE " + accounts + " SET balance = balance + ?, name = ?, updated_at = ? WHERE uuid = ?";
        String insert = "INSERT INTO " + transactions + " (created_at, account, account_name, type, amount, balance_after, "
                + "other, other_name, actor, source, note) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        return db.transaction((Connection c) -> {
            java.util.Map<UUID, Long> stored = new java.util.HashMap<>();
            for (Account a : changed) {
                int updated = 0;
                if (!a.absolute()) {
                    try (PreparedStatement ps = c.prepareStatement(add)) {
                        DatabaseService.bind(ps, a.balance() - a.synced(), a.name(), a.updatedAt(), a.uuid().toString());
                        updated = ps.executeUpdate();
                    }
                }
                if (updated == 0) {
                    try (PreparedStatement ps = c.prepareStatement(upsert)) {
                        DatabaseService.bind(ps, a.uuid().toString(), a.name(), a.balance(), a.createdAt(), a.updatedAt());
                        ps.executeUpdate();
                    }
                }
                try (PreparedStatement ps = c.prepareStatement("SELECT balance FROM " + accounts + " WHERE uuid = ?")) {
                    ps.setString(1, a.uuid().toString());
                    try (var rs = ps.executeQuery()) {
                        if (rs.next()) {
                            stored.put(a.uuid(), rs.getLong(1));
                        }
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement(insert)) {
                for (Transaction t : rows) {
                    DatabaseService.bind(ps, t.time(), t.account().toString(), clip(t.accountName(), 16), t.type().name(),
                            t.amount(), t.balanceAfter(), t.other() == null ? null : t.other().toString(),
                            clip(t.otherName(), 16), clip(t.actor(), 32), clip(t.source(), 48), clip(t.note(), 128));
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return stored;
        });
    }

    /** Shared mode: accounts another server may have changed (written at or after {@code since}). */
    public List<Account> changedSince(long since) throws SQLException {
        return db.select("SELECT * FROM " + accounts + " WHERE updated_at >= ?", this::mapAccount, since);
    }

    /** A page of one account's history, newest first. */
    public CompletableFuture<List<Transaction>> history(UUID account, int offset, int limit) {
        return db.selectAsync("SELECT * FROM " + transactions + " WHERE account = ? ORDER BY id DESC LIMIT ? OFFSET ?",
                AccountRepository::mapTx, account.toString(), limit, offset);
    }

    /** Money that entered or left the economy on one UTC day ({@code day} counts days since 1970-01-01), by kind and source. */
    public record Flow(String type, String source, long day, long sum, long count) {
    }

    /**
     * What the history table says came into the economy and went out of it since {@code sinceMillis}. Payments between
     * players are left out: they only move money. {@code source} is empty when the row has none.
     */
    public CompletableFuture<List<Flow>> flows(long sinceMillis) {
        String day = db.type() == dev.nexus.core.database.DatabaseType.MYSQL ? "created_at DIV 86400000" : "created_at / 86400000";
        return db.selectAsync("SELECT type, COALESCE(source, '') AS src, " + day + " AS day, SUM(amount) AS total, COUNT(*) AS n FROM "
                        + transactions + " WHERE created_at >= ? AND type NOT IN ('PAY_SENT', 'PAY_RECEIVED') GROUP BY type, src, "
                        + day, rs -> new Flow(rs.getString("type"), rs.getString("src"), rs.getLong("day"), rs.getLong("total"), rs.getLong("n")),
                sinceMillis);
    }

    /** True when a history row starts with {@code prefix} (the idempotency key marker written by the atomic ledger). */
    public boolean noteExists(String prefix) throws SQLException {
        return db.selectOne("SELECT 1 FROM " + transactions + " WHERE note LIKE ? LIMIT 1", rs -> 1, prefix + "%").isPresent();
    }

    public CompletableFuture<Integer> purgeOlderThan(long cutoffMillis) {
        return db.updateAsync("DELETE FROM " + transactions + " WHERE created_at < ?", cutoffMillis);
    }

    private static Transaction mapTx(ResultSet rs) throws SQLException {
        String other = rs.getString("other");
        TxType type;
        try {
            type = TxType.valueOf(rs.getString("type"));
        } catch (IllegalArgumentException e) {
            type = TxType.DEPOSIT;
        }
        return new Transaction(rs.getLong("id"), rs.getLong("created_at"), UUID.fromString(rs.getString("account")),
                rs.getString("account_name"), type, rs.getLong("amount"), rs.getLong("balance_after"),
                other == null ? null : UUID.fromString(other), rs.getString("other_name"), rs.getString("actor"),
                rs.getString("source"), rs.getString("note"));
    }

    private static String clip(String s, int max) {
        return s == null || s.length() <= max ? s : s.substring(0, max);
    }
}
