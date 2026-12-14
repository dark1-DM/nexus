package dev.nexus.bosses;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Tables boss_state (one row per world boss), boss_kills (one row per kill) and boss_damage (one row per rewarded player and kill). */
public final class BossStore {

    public record State(String key, String bossId, String status, long nextSpawn, String entity, String world, double x, double y, double z,
                        long spawnedAt, String ledger) {
        public static final String ALIVE = "ALIVE";
        public static final String WAITING = "WAITING";
    }

    public record Kill(String id, String bossId, String key, long killedAt, long durationMs, int participants, String topName, String instance) {
    }

    public record Row(String killId, UUID player, String name, double damage, int presence, int rank, String reason, String table, boolean claimed) {
    }

    private final DatabaseService db;
    private final String states;
    private final String kills;
    private final String damage;

    public BossStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.states = db.table("boss_state");
        this.kills = db.table("boss_kills");
        this.damage = db.table("boss_damage");
        db.migrate("bosses", List.of(Migration.of(1, "create boss tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + states + " (boss_key VARCHAR(64) NOT NULL PRIMARY KEY, boss_id VARCHAR(32) NOT NULL, status VARCHAR(8) NOT NULL, "
                        + "next_spawn BIGINT NOT NULL DEFAULT 0, entity VARCHAR(40) NOT NULL DEFAULT '', world VARCHAR(64) NOT NULL DEFAULT '', "
                        + "x DOUBLE NOT NULL DEFAULT 0, y DOUBLE NOT NULL DEFAULT 0, z DOUBLE NOT NULL DEFAULT 0, spawned_at BIGINT NOT NULL DEFAULT 0, "
                        + "ledger TEXT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + kills + " (id VARCHAR(40) NOT NULL PRIMARY KEY, boss_id VARCHAR(32) NOT NULL, boss_key VARCHAR(64) NOT NULL, "
                        + "killed_at BIGINT NOT NULL, duration_ms BIGINT NOT NULL, participants INT NOT NULL, top_name VARCHAR(32) NOT NULL DEFAULT '', "
                        + "instance VARCHAR(40) NOT NULL DEFAULT '')",
                "CREATE INDEX idx_" + kills + "_boss ON " + kills + " (boss_id, killed_at)",
                "CREATE TABLE IF NOT EXISTS " + damage + " (kill_id VARCHAR(40) NOT NULL, player VARCHAR(40) NOT NULL, name VARCHAR(32) NOT NULL, "
                        + "damage DOUBLE NOT NULL, presence INT NOT NULL, rank_no INT NOT NULL, reason VARCHAR(24) NOT NULL, reward_table VARCHAR(48) NOT NULL, "
                        + "claimed INT NOT NULL DEFAULT 0, PRIMARY KEY (kill_id, player))",
                "CREATE INDEX idx_" + damage + "_player ON " + damage + " (player, claimed)"))));
    }

    // ------------------------------------------------------------------ state

    public List<State> loadStates() throws SQLException {
        return db.select("SELECT boss_key, boss_id, status, next_spawn, entity, world, x, y, z, spawned_at, ledger FROM " + states,
                rs -> new State(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getString(5), rs.getString(6), rs.getDouble(7),
                        rs.getDouble(8), rs.getDouble(9), rs.getLong(10), rs.getString(11)));
    }

    public void saveState(State s) throws SQLException {
        int n = db.update("UPDATE " + states + " SET boss_id = ?, status = ?, next_spawn = ?, entity = ?, world = ?, x = ?, y = ?, z = ?, spawned_at = ?, ledger = ? WHERE boss_key = ?",
                s.bossId(), s.status(), s.nextSpawn(), s.entity(), s.world(), s.x(), s.y(), s.z(), s.spawnedAt(), s.ledger(), s.key());
        if (n == 0) {
            db.update("INSERT INTO " + states + " (boss_key, boss_id, status, next_spawn, entity, world, x, y, z, spawned_at, ledger) VALUES (?,?,?,?,?,?,?,?,?,?,?)",
                    s.key(), s.bossId(), s.status(), s.nextSpawn(), s.entity(), s.world(), s.x(), s.y(), s.z(), s.spawnedAt(), s.ledger());
        }
    }

    public void deleteState(String key) throws SQLException {
        db.update("DELETE FROM " + states + " WHERE boss_key = ?", key);
    }

    // ------------------------------------------------------------------ kills

    /** Writes the kill and one row per player in a single transaction, so a kill is either complete or absent. False when the kill id exists. */
    public boolean recordKill(Kill k, List<Row> rows) throws SQLException {
        return db.transaction(c -> {
            try (var ps = c.prepareStatement("SELECT 1 FROM " + kills + " WHERE id = ?")) {
                ps.setString(1, k.id());
                try (var rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return false;
                    }
                }
            }
            try (var ps = c.prepareStatement("INSERT INTO " + kills + " (id, boss_id, boss_key, killed_at, duration_ms, participants, top_name, instance) VALUES (?,?,?,?,?,?,?,?)")) {
                DatabaseService.bind(ps, k.id(), k.bossId(), k.key(), k.killedAt(), k.durationMs(), k.participants(), k.topName(), k.instance());
                ps.executeUpdate();
            }
            for (Row r : rows) {
                try (var ps = c.prepareStatement("INSERT INTO " + damage + " (kill_id, player, name, damage, presence, rank_no, reason, reward_table, claimed) VALUES (?,?,?,?,?,?,?,?,?)")) {
                    DatabaseService.bind(ps, r.killId(), r.player().toString(), r.name(), r.damage(), r.presence(), r.rank(), r.reason(), r.table(), r.claimed() ? 1 : 0);
                    ps.executeUpdate();
                }
            }
            return true;
        });
    }

    /** True for exactly one caller per row: the one that flipped it from unclaimed to claimed. */
    public boolean claim(String killId, UUID player) throws SQLException {
        return db.update("UPDATE " + damage + " SET claimed = 1 WHERE kill_id = ? AND player = ? AND claimed = 0 AND reward_table <> ''", killId, player.toString()) == 1;
    }

    /** Puts a claim back after the reward could not be given (the table vanished, the loot service errored). */
    public void unclaim(String killId, UUID player) throws SQLException {
        db.update("UPDATE " + damage + " SET claimed = 0 WHERE kill_id = ? AND player = ?", killId, player.toString());
    }

    public List<Row> unclaimedFor(UUID player) throws SQLException {
        return db.select("SELECT kill_id, player, name, damage, presence, rank_no, reason, reward_table, claimed FROM " + damage
                + " WHERE player = ? AND claimed = 0 AND reward_table <> ''", StoreRows::row, player.toString());
    }

    public List<Row> rowsOf(String killId) throws SQLException {
        return db.select("SELECT kill_id, player, name, damage, presence, rank_no, reason, reward_table, claimed FROM " + damage
                + " WHERE kill_id = ? ORDER BY CASE WHEN rank_no = 0 THEN 1 ELSE 0 END, rank_no, damage DESC", StoreRows::row, killId);
    }

    public Optional<Kill> lastKill(String bossId) throws SQLException {
        return db.selectOne("SELECT id, boss_id, boss_key, killed_at, duration_ms, participants, top_name, instance FROM " + kills
                + " WHERE boss_id = ? ORDER BY killed_at DESC LIMIT 1", StoreRows::kill, bossId);
    }

    public List<Kill> recent(String bossId, int limit) throws SQLException {
        return db.select("SELECT id, boss_id, boss_key, killed_at, duration_ms, participants, top_name, instance FROM " + kills
                + " WHERE boss_id = ? ORDER BY killed_at DESC LIMIT " + Math.max(1, limit), StoreRows::kill, bossId);
    }

    public int killCount(String bossId) throws SQLException {
        return db.selectOne("SELECT COUNT(*) FROM " + kills + " WHERE boss_id = ?", rs -> rs.getInt(1), bossId).orElse(0);
    }

    public int unclaimedCount() throws SQLException {
        return db.selectOne("SELECT COUNT(*) FROM " + damage + " WHERE claimed = 0 AND reward_table <> ''", rs -> rs.getInt(1)).orElse(0);
    }

    public int purge(long olderThan) throws SQLException {
        return db.transaction(c -> {
            try (var ps = c.prepareStatement("DELETE FROM " + damage + " WHERE kill_id IN (SELECT id FROM " + kills + " WHERE killed_at < ?) AND claimed = 1")) {
                ps.setLong(1, olderThan);
                ps.executeUpdate();
            }
            try (var ps = c.prepareStatement("DELETE FROM " + kills + " WHERE killed_at < ? AND id NOT IN (SELECT kill_id FROM " + damage + ")")) {
                ps.setLong(1, olderThan);
                return ps.executeUpdate();
            }
        });
    }

    private static final class StoreRows {
        static Row row(java.sql.ResultSet rs) throws SQLException {
            return new Row(rs.getString(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getDouble(4), rs.getInt(5), rs.getInt(6), rs.getString(7),
                    rs.getString(8), rs.getInt(9) != 0);
        }

        static Kill kill(java.sql.ResultSet rs) throws SQLException {
            return new Kill(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4), rs.getLong(5), rs.getInt(6), rs.getString(7), rs.getString(8));
        }
    }
}
