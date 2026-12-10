package dev.nexus.loot;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Pity counters per player: cached in memory, written asynchronously, table {@code loot_pity}; plus the sampled {@code loot_rolls} audit. */
public final class PityStore {

    private final DatabaseService db;
    private final String pity;
    private final String rolls;
    private final Map<UUID, Map<String, Integer>> cache = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Integer>> dirty = new ConcurrentHashMap<>();

    public PityStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.pity = db.table("loot_pity");
        this.rolls = db.table("loot_rolls");
        db.migrate("loot", List.of(Migration.of(1, "create loot tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + pity + " (player CHAR(36) NOT NULL, loot_key VARCHAR(100) NOT NULL, misses INT NOT NULL, PRIMARY KEY (player, loot_key))",
                "CREATE TABLE IF NOT EXISTS " + rolls + " (id " + d.type().autoIncrementPrimaryKey() + ", rolled_at BIGINT NOT NULL, player CHAR(36), "
                        + "loot_table VARCHAR(64) NOT NULL, entries VARCHAR(500) NOT NULL, roll_key VARCHAR(190))",
                "CREATE INDEX " + d.table("idx_loot_rolls_time") + " ON " + rolls + " (rolled_at)"))));
    }

    /** Loads a player's counters (blocking; call off the main thread or on join). */
    public void load(UUID player) throws SQLException {
        Map<String, Integer> m = new ConcurrentHashMap<>();
        db.select("SELECT loot_key, misses FROM " + pity + " WHERE player = ?", rs -> {
            m.put(rs.getString(1), rs.getInt(2));
            return null;
        }, player.toString());
        cache.put(player, m);
    }

    public void unload(UUID player) {
        flush(player);
        cache.remove(player);
    }

    /** A view for one player used by the engine. */
    public LootEngine.Pity forPlayer(UUID player) {
        Map<String, Integer> m = cache.computeIfAbsent(player, k -> new ConcurrentHashMap<>());
        return new LootEngine.Pity() {
            @Override
            public int misses(String table, String entry) {
                return m.getOrDefault(table + "/" + entry, 0);
            }

            @Override
            public void set(String table, String entry, int misses) {
                m.put(table + "/" + entry, misses);
                dirty.computeIfAbsent(player, k -> new ConcurrentHashMap<>()).put(table + "/" + entry, misses);
            }
        };
    }

    /** Writes changed counters in the background. */
    public void flush(UUID player) {
        Map<String, Integer> changes = dirty.remove(player);
        if (changes == null || changes.isEmpty()) {
            return;
        }
        db.runAsync(c -> {
            for (var e : changes.entrySet()) {
                try (var st = c.prepareStatement("DELETE FROM " + pity + " WHERE player = ? AND loot_key = ?")) {
                    st.setString(1, player.toString());
                    st.setString(2, e.getKey());
                    st.executeUpdate();
                }
                try (var st = c.prepareStatement("INSERT INTO " + pity + " (player, loot_key, misses) VALUES (?,?,?)")) {
                    st.setString(1, player.toString());
                    st.setString(2, e.getKey());
                    st.setInt(3, e.getValue());
                    st.executeUpdate();
                }
            }
        });
    }

    public void flushAll() {
        List.copyOf(dirty.keySet()).forEach(this::flush);
    }

    public void audit(UUID player, String table, List<String> entries, String key) {
        String joined = String.join(",", entries);
        db.updateAsync("INSERT INTO " + rolls + " (rolled_at, player, loot_table, entries, roll_key) VALUES (?,?,?,?,?)",
                System.currentTimeMillis(), player == null ? null : player.toString(), table,
                joined.length() > 500 ? joined.substring(0, 500) : joined, key);
    }

    public void purgeAudit(long olderThan) {
        db.updateAsync("DELETE FROM " + rolls + " WHERE rolled_at < ?", olderThan);
    }

    public int auditRows() throws SQLException {
        return db.selectOne("SELECT COUNT(*) FROM " + rolls, rs -> rs.getInt(1)).orElse(0);
    }
}
