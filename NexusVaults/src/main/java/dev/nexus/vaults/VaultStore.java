package dev.nexus.vaults;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Tables {@code vaults} (one row per vault page), {@code vault_bought} and {@code vault_log}. A row is written only by
 * the server that holds its lease, so two servers sharing a database can't both change one vault.
 * <p>
 * An owner is a player uuid, {@code g:<guild uuid>} or {@code r:<player uuid>} (items of a disbanded guild).
 */
final class VaultStore {

    record Move(long at, String player, String action, int amount, String item) {
    }

    private final DatabaseService db;
    private final String vaults;
    private final String bought;
    private final String log;

    VaultStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.vaults = db.table("vaults");
        this.bought = db.table("vault_bought");
        this.log = db.table("vault_log");
        db.migrate("vaults", List.of(Migration.of(1, "create vault tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + vaults + " (owner VARCHAR(40) NOT NULL, page INT NOT NULL, data TEXT NOT NULL, "
                        + "holder VARCHAR(36) NOT NULL, lease BIGINT NOT NULL, version BIGINT NOT NULL, PRIMARY KEY (owner, page))",
                "CREATE TABLE IF NOT EXISTS " + bought + " (uuid CHAR(36) NOT NULL PRIMARY KEY, pages INT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + log + " (owner VARCHAR(40) NOT NULL, at BIGINT NOT NULL, player VARCHAR(32) NOT NULL, "
                        + "action VARCHAR(4) NOT NULL, amount INT NOT NULL, item VARCHAR(64) NOT NULL)",
                "CREATE INDEX " + d.table("vault_log_owner") + " ON " + log + " (owner, at)"))));
    }

    /**
     * Takes the lease of a page (creating it when new) and returns its contents; null when another server holds it.
     * Runs in {@code lane}'s queue, so it sees every earlier write of the same owner.
     */
    CompletableFuture<String> acquire(UUID lane, String owner, int page, String holder, long now, long until) {
        return db.forPlayer(lane).transactionAsync(c -> {
            try (var st = c.prepareStatement("SELECT data, holder, lease FROM " + vaults + " WHERE owner = ? AND page = ?")) {
                st.setString(1, owner);
                st.setInt(2, page);
                try (var rs = st.executeQuery()) {
                    if (!rs.next()) {
                        try (var insert = c.prepareStatement("INSERT INTO " + vaults + " (owner, page, data, holder, lease, version) VALUES (?,?,'',?,?,0)")) {
                            insert.setString(1, owner);
                            insert.setInt(2, page);
                            insert.setString(3, holder);
                            insert.setLong(4, until);
                            insert.executeUpdate();
                        }
                        return "";
                    }
                    String data = rs.getString(1);
                    String current = rs.getString(2);
                    if (!current.isEmpty() && !current.equals(holder) && rs.getLong(3) > now) {
                        return null;
                    }
                    try (var take = c.prepareStatement("UPDATE " + vaults + " SET holder = ?, lease = ? WHERE owner = ? AND page = ? AND holder = ? AND lease = ?")) {
                        take.setString(1, holder);
                        take.setLong(2, until);
                        take.setString(3, owner);
                        take.setInt(4, page);
                        take.setString(5, current);
                        take.setLong(6, rs.getLong(3));
                        return take.executeUpdate() == 1 ? data : null;
                    }
                }
            }
        });
    }

    private String writeSql() {
        return "UPDATE " + vaults + " SET data = ?, holder = ?, lease = ?, version = version + 1 WHERE owner = ? AND page = ? AND holder = ?";
    }

    /** Writes a page we hold; {@code release} gives the lease back. 0 rows means the lease was lost. */
    CompletableFuture<Integer> write(UUID lane, String owner, int page, String data, String holder, long until, boolean release) {
        return db.forPlayer(lane).updateAsync(writeSql(), data, release ? "" : holder, release ? 0L : until, owner, page, holder);
    }

    /** The same, waiting for it (shutdown). */
    void writeNow(UUID lane, String owner, int page, String data, String holder) throws SQLException {
        db.forPlayer(lane).runBlocking(c -> {
            try (var st = c.prepareStatement(writeSql())) {
                dev.nexus.core.database.PlayerDatabase.bind(st, data, "", 0L, owner, page, holder);
                st.executeUpdate();
            }
        }, 10);
    }

    CompletableFuture<Integer> bought(UUID player) {
        return db.forPlayer(player).selectOneAsync("SELECT pages FROM " + bought + " WHERE uuid = ?", rs -> rs.getInt(1), player)
                .thenApply(o -> o.orElse(0));
    }

    CompletableFuture<Void> setBought(UUID player, int pages) {
        return db.forPlayer(player).updateAsync(db.type().upsert(bought, List.of("uuid"), List.of("uuid", "pages")), player, pages)
                .thenApply(n -> null);
    }

    void log(UUID lane, String owner, Move m) {
        db.forPlayer(lane).updateAsync("INSERT INTO " + log + " (owner, at, player, action, amount, item) VALUES (?,?,?,?,?,?)",
                owner, m.at(), m.player(), m.action(), m.amount(), m.item());
    }

    CompletableFuture<List<Move>> moves(UUID lane, String owner, int limit) {
        return db.forPlayer(lane).selectAsync("SELECT at, player, action, amount, item FROM " + log + " WHERE owner = ? ORDER BY at DESC LIMIT " + limit,
                rs -> new Move(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getString(5)), owner);
    }

    /** Gives a disbanded guild's pages to its leader as recovery pages, after the ones already waiting. */
    void toRecovery(String guildOwner, String recoveryOwner) throws SQLException {
        db.transaction(c -> {
            int next = 1;
            try (var st = c.prepareStatement("SELECT MAX(page) FROM " + vaults + " WHERE owner = ?")) {
                st.setString(1, recoveryOwner);
                try (var rs = st.executeQuery()) {
                    if (rs.next()) {
                        next = rs.getInt(1) + 1;
                    }
                }
            }
            List<Integer> pages = new java.util.ArrayList<>();
            try (var st = c.prepareStatement("SELECT page FROM " + vaults + " WHERE owner = ? AND data <> '' ORDER BY page")) {
                st.setString(1, guildOwner);
                try (var rs = st.executeQuery()) {
                    while (rs.next()) {
                        pages.add(rs.getInt(1));
                    }
                }
            }
            for (int page : pages) {
                try (var st = c.prepareStatement("UPDATE " + vaults + " SET owner = ?, page = ?, holder = '', lease = 0 WHERE owner = ? AND page = ?")) {
                    st.setString(1, recoveryOwner);
                    st.setInt(2, next++);
                    st.setString(3, guildOwner);
                    st.setInt(4, page);
                    st.executeUpdate();
                }
            }
            return null;
        });
    }

    List<Integer> pagesWithItems(String owner) throws SQLException {
        return db.select("SELECT page FROM " + vaults + " WHERE owner = ? AND data <> '' ORDER BY page", rs -> rs.getInt(1), owner);
    }
}
