package dev.nexus.dungeons;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Tables dungeon_runs, dungeon_records, dungeon_lockouts, dungeon_keys and dungeon_claims. Every change that must happen exactly once
 * (spending keys, refunding them, completing a run) is one transaction guarded by the state the run is in.
 */
public final class DungeonStore {

    public static final String PREPARING = "PREPARING";
    public static final String ACTIVE = "ACTIVE";
    public static final String COMPLETED = "COMPLETED";
    public static final String FAILED = "FAILED";
    public static final String ABORTED = "ABORTED";

    public record RunRow(String id, String dungeon, String difficulty, String server, UUID leader, List<UUID> members, String state, String instance,
                         long seed, long startedAt, long endedAt, long durationMs, Map<UUID, Integer> keysSpent) {
    }

    public record Record(String dungeon, String difficulty, UUID player, String name, long bestMs, int clears, long firstClearAt, long lastClearAt) {
    }

    public record Claim(String runId, UUID player, String kind, String table, boolean done) {
    }

    private final DatabaseService db;
    private final String runs;
    private final String records;
    private final String lockouts;
    private final String keys;
    private final String claims;

    public DungeonStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.runs = db.table("dungeon_runs");
        this.records = db.table("dungeon_records");
        this.lockouts = db.table("dungeon_lockouts");
        this.keys = db.table("dungeon_keys");
        this.claims = db.table("dungeon_claims");
        db.migrate("dungeons", List.of(Migration.of(1, "create dungeon tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + runs + " (id VARCHAR(40) NOT NULL PRIMARY KEY, dungeon_id VARCHAR(24) NOT NULL, difficulty VARCHAR(16) NOT NULL, "
                        + "server_id VARCHAR(32) NOT NULL, leader VARCHAR(40) NOT NULL, members TEXT NOT NULL, state VARCHAR(12) NOT NULL, "
                        + "instance_id VARCHAR(24) NOT NULL DEFAULT '', seed BIGINT NOT NULL, started_at BIGINT NOT NULL, ended_at BIGINT NOT NULL DEFAULT 0, "
                        + "duration_ms BIGINT NOT NULL DEFAULT 0, keys_spent TEXT NOT NULL)",
                "CREATE INDEX idx_" + runs + "_state ON " + runs + " (server_id, state)",
                "CREATE INDEX idx_" + runs + "_dungeon ON " + runs + " (dungeon_id, difficulty, state, duration_ms)",
                "CREATE TABLE IF NOT EXISTS " + records + " (dungeon_id VARCHAR(24) NOT NULL, difficulty VARCHAR(16) NOT NULL, player VARCHAR(40) NOT NULL, "
                        + "name VARCHAR(32) NOT NULL, best_ms BIGINT NOT NULL, clears INT NOT NULL, first_clear_at BIGINT NOT NULL, last_clear_at BIGINT NOT NULL, "
                        + "PRIMARY KEY (dungeon_id, difficulty, player))",
                "CREATE TABLE IF NOT EXISTS " + lockouts + " (player VARCHAR(40) NOT NULL, dungeon_id VARCHAR(24) NOT NULL, win VARCHAR(16) NOT NULL, "
                        + "clears INT NOT NULL, PRIMARY KEY (player, dungeon_id, win))",
                "CREATE TABLE IF NOT EXISTS " + keys + " (player VARCHAR(40) NOT NULL, dungeon_id VARCHAR(24) NOT NULL, amount INT NOT NULL, "
                        + "PRIMARY KEY (player, dungeon_id))",
                "CREATE TABLE IF NOT EXISTS " + claims + " (run_id VARCHAR(40) NOT NULL, player VARCHAR(40) NOT NULL, kind VARCHAR(40) NOT NULL, "
                        + "reward_table VARCHAR(48) NOT NULL, done INT NOT NULL DEFAULT 0, PRIMARY KEY (run_id, player, kind))",
                "CREATE INDEX idx_" + claims + "_player ON " + claims + " (player, done)"))));
    }

    // ------------------------------------------------------------------ keys

    public int keys(UUID player, String dungeon) throws SQLException {
        return db.selectOne("SELECT amount FROM " + keys + " WHERE player = ? AND dungeon_id = ?", rs -> rs.getInt(1), player.toString(), dungeon).orElse(0);
    }

    public void addKeys(UUID player, String dungeon, int amount) throws SQLException {
        db.transaction(c -> {
            addKeys(c, player, dungeon, amount);
            return null;
        });
    }

    private void addKeys(Connection c, UUID player, String dungeon, int amount) throws SQLException {
        int n;
        try (PreparedStatement ps = c.prepareStatement("UPDATE " + keys + " SET amount = amount + ? WHERE player = ? AND dungeon_id = ?")) {
            DatabaseService.bind(ps, amount, player.toString(), dungeon);
            n = ps.executeUpdate();
        }
        if (n == 0) {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + keys + " (player, dungeon_id, amount) VALUES (?,?,?)")) {
                DatabaseService.bind(ps, player.toString(), dungeon, amount);
                ps.executeUpdate();
            }
        }
    }

    /** Takes keys; false when the player has fewer. */
    public boolean takeKeys(UUID player, String dungeon, int amount) throws SQLException {
        return db.update("UPDATE " + keys + " SET amount = amount - ? WHERE player = ? AND dungeon_id = ? AND amount >= ?", amount, player.toString(), dungeon, amount) == 1;
    }

    // ------------------------------------------------------------------ runs

    /**
     * Writes a new run and takes the keys in one transaction. The result is empty on success, or the player who lacks a key (nothing was
     * changed then).
     */
    public Optional<UUID> beginRun(RunRow run, int keyCost) throws SQLException {
        return db.transaction(c -> {
            Map<UUID, Integer> spent = new LinkedHashMap<>();
            if (keyCost > 0) {
                for (UUID m : run.members()) {
                    try (PreparedStatement ps = c.prepareStatement("UPDATE " + keys + " SET amount = amount - ? WHERE player = ? AND dungeon_id = ? AND amount >= ?")) {
                        DatabaseService.bind(ps, keyCost, m.toString(), run.dungeon(), keyCost);
                        if (ps.executeUpdate() != 1) {
                            c.rollback();
                            return Optional.of(m);
                        }
                    }
                    spent.put(m, keyCost);
                }
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + runs + " (id, dungeon_id, difficulty, server_id, leader, members, state, instance_id, seed, started_at, ended_at, duration_ms, keys_spent) VALUES (?,?,?,?,?,?,?,?,?,?,0,0,?)")) {
                DatabaseService.bind(ps, run.id(), run.dungeon(), run.difficulty(), run.server(), run.leader().toString(), join(run.members()), PREPARING, run.instance(),
                        run.seed(), run.startedAt(), encode(spent));
                ps.executeUpdate();
            }
            return Optional.<UUID>empty();
        });
    }

    public boolean activate(String runId, String instanceId) throws SQLException {
        return db.update("UPDATE " + runs + " SET state = ?, instance_id = ? WHERE id = ? AND state = ?", ACTIVE, instanceId, runId, PREPARING) == 1;
    }

    /** Ends a run that did not finish and gives the keys back. True only for the call that changed the state, so the refund happens once. */
    public boolean abort(String runId, long now) throws SQLException {
        return db.transaction(c -> {
            Map<UUID, Integer> spent = new LinkedHashMap<>();
            String dungeon;
            try (PreparedStatement ps = c.prepareStatement("SELECT dungeon_id, keys_spent FROM " + runs + " WHERE id = ? AND state IN (?, ?)")) {
                DatabaseService.bind(ps, runId, PREPARING, ACTIVE);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return false;
                    }
                    dungeon = rs.getString(1);
                    decode(rs.getString(2), spent);
                }
            }
            int n;
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + runs + " SET state = ?, ended_at = ? WHERE id = ? AND state IN (?, ?)")) {
                DatabaseService.bind(ps, ABORTED, now, runId, PREPARING, ACTIVE);
                n = ps.executeUpdate();
            }
            if (n != 1) {
                return false;
            }
            for (Map.Entry<UUID, Integer> e : spent.entrySet()) {
                addKeys(c, e.getKey(), dungeon, e.getValue());
            }
            return true;
        });
    }

    /** ACTIVE to FAILED (no refund). True for the one call that did it. */
    public boolean fail(String runId, long now, long durationMs) throws SQLException {
        return db.update("UPDATE " + runs + " SET state = ?, ended_at = ?, duration_ms = ? WHERE id = ? AND state = ?", FAILED, now, durationMs, runId, ACTIVE) == 1;
    }

    /**
     * ACTIVE to COMPLETED, plus the lockout count, the personal records and the reward claims of every member, in one transaction. False
     * when the run was not active any more (it already ended some other way).
     */
    public boolean complete(String runId, String dungeon, String difficulty, long now, long durationMs, Map<UUID, String> members, String lockoutWindow,
                            String rewardTable) throws SQLException {
        return db.transaction(c -> {
            int n;
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + runs + " SET state = ?, ended_at = ?, duration_ms = ? WHERE id = ? AND state = ?")) {
                DatabaseService.bind(ps, COMPLETED, now, durationMs, runId, ACTIVE);
                n = ps.executeUpdate();
            }
            if (n != 1) {
                return false;
            }
            for (Map.Entry<UUID, String> m : members.entrySet()) {
                String player = m.getKey().toString();
                if (!lockoutWindow.isEmpty()) {
                    int u;
                    try (PreparedStatement ps = c.prepareStatement("UPDATE " + lockouts + " SET clears = clears + 1 WHERE player = ? AND dungeon_id = ? AND win = ?")) {
                        DatabaseService.bind(ps, player, dungeon, lockoutWindow);
                        u = ps.executeUpdate();
                    }
                    if (u == 0) {
                        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + lockouts + " (player, dungeon_id, win, clears) VALUES (?,?,?,1)")) {
                            DatabaseService.bind(ps, player, dungeon, lockoutWindow);
                            ps.executeUpdate();
                        }
                    }
                }
                int u;
                try (PreparedStatement ps = c.prepareStatement("UPDATE " + records + " SET clears = clears + 1, last_clear_at = ?, name = ?, "
                        + "best_ms = CASE WHEN ? < best_ms THEN ? ELSE best_ms END WHERE dungeon_id = ? AND difficulty = ? AND player = ?")) {
                    DatabaseService.bind(ps, now, m.getValue(), durationMs, durationMs, dungeon, difficulty, player);
                    u = ps.executeUpdate();
                }
                if (u == 0) {
                    try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + records + " (dungeon_id, difficulty, player, name, best_ms, clears, first_clear_at, last_clear_at) VALUES (?,?,?,?,?,1,?,?)")) {
                        DatabaseService.bind(ps, dungeon, difficulty, player, m.getValue(), durationMs, now, now);
                        ps.executeUpdate();
                    }
                }
                if (!rewardTable.isBlank()) {
                    try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + claims + " (run_id, player, kind, reward_table, done) VALUES (?,?,?,?,0)")) {
                        DatabaseService.bind(ps, runId, player, "final", rewardTable);
                        ps.executeUpdate();
                    }
                }
            }
            return true;
        });
    }

    public List<RunRow> unfinishedOf(String server) throws SQLException {
        return db.select("SELECT id, dungeon_id, difficulty, server_id, leader, members, state, instance_id, seed, started_at, ended_at, duration_ms, keys_spent FROM " + runs
                + " WHERE server_id = ? AND state IN (?, ?)", DungeonStore::run, server, PREPARING, ACTIVE);
    }

    public Optional<RunRow> run(String id) throws SQLException {
        return db.selectOne("SELECT id, dungeon_id, difficulty, server_id, leader, members, state, instance_id, seed, started_at, ended_at, duration_ms, keys_spent FROM " + runs
                + " WHERE id = ?", DungeonStore::run, id);
    }

    public int countRuns(String state) throws SQLException {
        return db.selectOne("SELECT COUNT(*) FROM " + runs + " WHERE state = ?", rs -> rs.getInt(1), state).orElse(0);
    }

    // ------------------------------------------------------------------ lockouts and records

    public int clearsIn(UUID player, String dungeon, String window) throws SQLException {
        if (window.isEmpty()) {
            return 0;
        }
        return db.selectOne("SELECT clears FROM " + lockouts + " WHERE player = ? AND dungeon_id = ? AND win = ?", rs -> rs.getInt(1), player.toString(), dungeon, window).orElse(0);
    }

    public Optional<Record> recordOf(String dungeon, String difficulty, UUID player) throws SQLException {
        return db.selectOne("SELECT dungeon_id, difficulty, player, name, best_ms, clears, first_clear_at, last_clear_at FROM " + records
                + " WHERE dungeon_id = ? AND difficulty = ? AND player = ?", DungeonStore::record, dungeon, difficulty, player.toString());
    }

    public List<Record> fastest(String dungeon, String difficulty, int limit) throws SQLException {
        return db.select("SELECT dungeon_id, difficulty, player, name, best_ms, clears, first_clear_at, last_clear_at FROM " + records
                + " WHERE dungeon_id = ? AND difficulty = ? ORDER BY best_ms ASC, first_clear_at ASC LIMIT " + Math.max(1, limit), DungeonStore::record, dungeon, difficulty);
    }

    /** The first clear: the member with the earliest first_clear_at, or empty when nobody cleared it. */
    public Optional<Record> firstClear(String dungeon, String difficulty) throws SQLException {
        return db.selectOne("SELECT dungeon_id, difficulty, player, name, best_ms, clears, first_clear_at, last_clear_at FROM " + records
                + " WHERE dungeon_id = ? AND difficulty = ? ORDER BY first_clear_at ASC LIMIT 1", DungeonStore::record, dungeon, difficulty);
    }

    /** The fastest completed run of a party (not just a member's own best). */
    public Optional<RunRow> fastestRun(String dungeon, String difficulty) throws SQLException {
        return db.selectOne("SELECT id, dungeon_id, difficulty, server_id, leader, members, state, instance_id, seed, started_at, ended_at, duration_ms, keys_spent FROM " + runs
                + " WHERE dungeon_id = ? AND difficulty = ? AND state = ? ORDER BY duration_ms ASC LIMIT 1", DungeonStore::run, dungeon, difficulty, COMPLETED);
    }

    // ------------------------------------------------------------------ claims

    /** Records that a reward is owed. False when the same claim exists already, which is how a second chest click or a second completion is refused. */
    public boolean addClaim(String runId, UUID player, String kind, String table) throws SQLException {
        return db.transaction(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM " + claims + " WHERE run_id = ? AND player = ? AND kind = ?")) {
                DatabaseService.bind(ps, runId, player.toString(), kind);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return false;
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + claims + " (run_id, player, kind, reward_table, done) VALUES (?,?,?,?,0)")) {
                DatabaseService.bind(ps, runId, player.toString(), kind, table);
                ps.executeUpdate();
            }
            return true;
        });
    }

    /** True for the one caller that flipped the claim to done: that caller gives the reward. */
    public boolean markDone(String runId, UUID player, String kind) throws SQLException {
        return db.update("UPDATE " + claims + " SET done = 1 WHERE run_id = ? AND player = ? AND kind = ? AND done = 0", runId, player.toString(), kind) == 1;
    }

    public void reopen(String runId, UUID player, String kind) throws SQLException {
        db.update("UPDATE " + claims + " SET done = 0 WHERE run_id = ? AND player = ? AND kind = ?", runId, player.toString(), kind);
    }

    public List<Claim> pendingOf(UUID player) throws SQLException {
        return db.select("SELECT run_id, player, kind, reward_table, done FROM " + claims + " WHERE player = ? AND done = 0", DungeonStore::claim, player.toString());
    }

    public List<Claim> claimsOf(String runId) throws SQLException {
        return db.select("SELECT run_id, player, kind, reward_table, done FROM " + claims + " WHERE run_id = ?", DungeonStore::claim, runId);
    }

    public int pendingCount() throws SQLException {
        return db.selectOne("SELECT COUNT(*) FROM " + claims + " WHERE done = 0", rs -> rs.getInt(1)).orElse(0);
    }

    // ------------------------------------------------------------------ mapping

    private static String join(List<UUID> ids) {
        List<String> out = new ArrayList<>();
        ids.forEach(i -> out.add(i.toString()));
        return String.join(",", out);
    }

    private static String encode(Map<UUID, Integer> spent) {
        List<String> out = new ArrayList<>();
        spent.forEach((k, v) -> out.add(k + ":" + v));
        return String.join(";", out);
    }

    private static void decode(String text, Map<UUID, Integer> into) {
        if (text == null || text.isBlank()) {
            return;
        }
        for (String part : text.split(";")) {
            String[] f = part.split(":");
            if (f.length == 2) {
                try {
                    into.put(UUID.fromString(f[0]), Integer.parseInt(f[1]));
                } catch (IllegalArgumentException e) {
                    // a damaged entry costs that one refund; the rest still goes back
                }
            }
        }
    }

    private static RunRow run(ResultSet rs) throws SQLException {
        List<UUID> members = new ArrayList<>();
        for (String m : rs.getString(6).split(",")) {
            if (!m.isBlank()) {
                members.add(UUID.fromString(m));
            }
        }
        Map<UUID, Integer> spent = new LinkedHashMap<>();
        decode(rs.getString(13), spent);
        return new RunRow(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), UUID.fromString(rs.getString(5)), members, rs.getString(7), rs.getString(8),
                rs.getLong(9), rs.getLong(10), rs.getLong(11), rs.getLong(12), spent);
    }

    private static Record record(ResultSet rs) throws SQLException {
        return new Record(rs.getString(1), rs.getString(2), UUID.fromString(rs.getString(3)), rs.getString(4), rs.getLong(5), rs.getInt(6), rs.getLong(7), rs.getLong(8));
    }

    private static Claim claim(ResultSet rs) throws SQLException {
        return new Claim(rs.getString(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getString(4), rs.getInt(5) != 0);
    }
}
