package dev.nexus.trade;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Completed trades in the shared Nexus database: table {@code trade_log}. */
public final class TradeRepository {

    /** One finished trade. {@code aItems}/{@code bItems} are readable summaries such as "4x DIAMOND, 1x ELYTRA". */
    public record Entry(long id, long at, UUID a, String aName, UUID b, String bName, double aMoney, double bMoney,
                        String aItems, String bItems) {
        public boolean involves(UUID player) {
            return a.equals(player) || b.equals(player);
        }
    }

    private final DatabaseService db;
    private final String log;

    public TradeRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.log = db.table("trade_log");
        db.migrate("trade", List.of(Migration.of(1, "create trade log", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + log + " ("
                        + "id " + d.type().autoIncrementPrimaryKey() + ", "
                        + "traded_at BIGINT NOT NULL, "
                        + "player_a CHAR(36) NOT NULL, a_name VARCHAR(32) NOT NULL, "
                        + "player_b CHAR(36) NOT NULL, b_name VARCHAR(32) NOT NULL, "
                        + "a_money DOUBLE NOT NULL, b_money DOUBLE NOT NULL, "
                        + "a_items VARCHAR(1000) NOT NULL, b_items VARCHAR(1000) NOT NULL)",
                "CREATE INDEX " + d.table("idx_trade_log_a") + " ON " + log + " (player_a)",
                "CREATE INDEX " + d.table("idx_trade_log_b") + " ON " + log + " (player_b)",
                "CREATE INDEX " + d.table("idx_trade_log_at") + " ON " + log + " (traded_at)"))));
    }

    public CompletableFuture<Integer> insert(Entry e) {
        return db.forPlayer(e.a()).updateAsync("INSERT INTO " + log + " (traded_at, player_a, a_name, player_b, b_name, a_money, b_money, a_items, b_items) VALUES (?,?,?,?,?,?,?,?,?)",
                e.at(), e.a().toString(), e.aName(), e.b().toString(), e.bName(), e.aMoney(), e.bMoney(), cut(e.aItems()), cut(e.bItems()));
    }

    /** Writes the log row inside a transaction the caller owns (the one that marks the trade done). */
    void insertIn(java.sql.Connection c, Entry e) throws SQLException {
        try (var st = c.prepareStatement("INSERT INTO " + log + " (traded_at, player_a, a_name, player_b, b_name, a_money, b_money, a_items, b_items) VALUES (?,?,?,?,?,?,?,?,?)")) {
            st.setLong(1, e.at());
            st.setString(2, e.a().toString());
            st.setString(3, e.aName());
            st.setString(4, e.b().toString());
            st.setString(5, e.bName());
            st.setDouble(6, e.aMoney());
            st.setDouble(7, e.bMoney());
            st.setString(8, cut(e.aItems()));
            st.setString(9, cut(e.bItems()));
            st.executeUpdate();
        }
    }

    private static String cut(String text) {
        return text.length() <= 1000 ? text : text.substring(0, 997) + "...";
    }

    /** Newest first. */
    public CompletableFuture<List<Entry>> history(UUID player, int limit) {
        return db.forPlayer(player).selectAsync("SELECT id, traded_at, player_a, a_name, player_b, b_name, a_money, b_money, a_items, b_items FROM " + log
                        + " WHERE player_a = ? OR player_b = ? ORDER BY id DESC LIMIT " + Math.max(1, limit),
                rs -> new Entry(rs.getLong(1), rs.getLong(2), UUID.fromString(rs.getString(3)), rs.getString(4),
                        UUID.fromString(rs.getString(5)), rs.getString(6), rs.getDouble(7), rs.getDouble(8), rs.getString(9), rs.getString(10)),
                player.toString(), player.toString());
    }

    public CompletableFuture<Integer> purgeOlderThan(long cutoff) {
        return db.updateAsync("DELETE FROM " + log + " WHERE traded_at < ?", cutoff);
    }

    public CompletableFuture<Integer> count() {
        return db.selectAsync("SELECT COUNT(*) FROM " + log, rs -> rs.getInt(1)).thenApply(l -> l.isEmpty() ? 0 : l.get(0));
    }
}
