package dev.nexus.forge;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code forge_log} (every attempt) and {@code forge_pity} (failed upgrades in a row per player). */
public final class ForgeStore {

    public record Entry(long at, UUID player, String action, String item, int from, int to, String outcome, double chance, double cost) {
    }

    private final DatabaseService db;
    private final String log;
    private final String pity;

    public ForgeStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.log = db.table("forge_log");
        this.pity = db.table("forge_pity");
        db.migrate("forge", List.of(Migration.of(1, "create forge tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + log + " (id " + d.type().autoIncrementPrimaryKey() + ", at_ms BIGINT NOT NULL, player CHAR(36) NOT NULL, action VARCHAR(16) NOT NULL, "
                        + "item VARCHAR(64) NOT NULL, from_level INT NOT NULL, to_level INT NOT NULL, outcome VARCHAR(16) NOT NULL, chance DOUBLE NOT NULL, cost DOUBLE NOT NULL)",
                "CREATE INDEX " + d.table("idx_forge_log_player") + " ON " + log + " (player)",
                "CREATE TABLE IF NOT EXISTS " + pity + " (player CHAR(36) NOT NULL PRIMARY KEY, fails INT NOT NULL)"))));
    }

    public CompletableFuture<Integer> record(UUID player, String action, String item, int from, int to, String outcome, double chance, double cost) {
        return db.updateAsync("INSERT INTO " + log + " (at_ms, player, action, item, from_level, to_level, outcome, chance, cost) VALUES (?,?,?,?,?,?,?,?,?)",
                System.currentTimeMillis(), player.toString(), action, item, from, to, outcome, chance, cost);
    }

    public CompletableFuture<List<Entry>> recent(UUID player, int limit) {
        return db.selectAsync("SELECT at_ms, player, action, item, from_level, to_level, outcome, chance, cost FROM " + log + " WHERE player = ? ORDER BY id DESC LIMIT " + limit,
                rs -> new Entry(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getString(4), rs.getInt(5), rs.getInt(6), rs.getString(7),
                        rs.getDouble(8), rs.getDouble(9)), player.toString());
    }

    public CompletableFuture<Integer> count(String outcome) {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + log + " WHERE outcome = ?", rs -> rs.getInt(1), outcome).thenApply(o -> o.orElse(0));
    }

    public int fails(UUID player) throws SQLException {
        return db.selectOne("SELECT fails FROM " + pity + " WHERE player = ?", rs -> rs.getInt(1), player.toString()).orElse(0);
    }

    public CompletableFuture<Void> setFails(UUID player, int fails) {
        return db.runAsync(c -> {
            try (var del = c.prepareStatement("DELETE FROM " + pity + " WHERE player = ?")) {
                del.setString(1, player.toString());
                del.executeUpdate();
            }
            if (fails > 0) {
                try (var ins = c.prepareStatement("INSERT INTO " + pity + " (player, fails) VALUES (?,?)")) {
                    ins.setString(1, player.toString());
                    ins.setInt(2, fails);
                    ins.executeUpdate();
                }
            }
        });
    }
}
