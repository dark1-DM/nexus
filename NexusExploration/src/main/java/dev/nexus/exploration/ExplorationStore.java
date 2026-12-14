package dev.nexus.exploration;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Tables {@code explore_discoveries} (primary key player and key, so a discovery exists once), {@code explore_relics}
 * (one row per relic; the claim is a single conditional UPDATE, so exactly one player can win it) and {@code explore_codex}
 * (a completed page, also keyed so its reward is given once).
 */
public final class ExplorationStore {

    public record Found(String key, long at, String world, int x, int y, int z) {
    }

    public record RelicRow(String id, String world, int x, int y, int z, long placementId, UUID claimedBy, String claimedName, long claimedAt) {
        public boolean claimed() {
            return claimedBy != null;
        }
    }

    public static final class Loaded {
        public final Map<String, Found> found = new HashMap<>();
        public final Set<String> pages = new HashSet<>();
    }

    private final DatabaseService db;
    private final String discoveries;
    private final String relics;
    private final String codex;

    public ExplorationStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.discoveries = db.table("explore_discoveries");
        this.relics = db.table("explore_relics");
        this.codex = db.table("explore_codex");
        db.migrate("exploration", List.of(Migration.of(1, "create exploration tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + discoveries + " (uuid CHAR(36) NOT NULL, dkey VARCHAR(100) NOT NULL, found_at BIGINT NOT NULL, "
                        + "world VARCHAR(64) NOT NULL, x INT NOT NULL, y INT NOT NULL, z INT NOT NULL, PRIMARY KEY (uuid, dkey))",
                "CREATE TABLE IF NOT EXISTS " + relics + " (relic_id VARCHAR(48) NOT NULL PRIMARY KEY, world VARCHAR(64) NOT NULL, x INT NOT NULL, "
                        + "y INT NOT NULL, z INT NOT NULL, placement_id BIGINT NOT NULL, claimed_by CHAR(36) NULL, claimed_name VARCHAR(32) NULL, "
                        + "claimed_at BIGINT NOT NULL DEFAULT 0)",
                "CREATE TABLE IF NOT EXISTS " + codex + " (uuid CHAR(36) NOT NULL, page VARCHAR(48) NOT NULL, completed_at BIGINT NOT NULL, "
                        + "PRIMARY KEY (uuid, page))"))));
    }

    public CompletableFuture<Loaded> load(UUID uuid) {
        return db.forPlayer(uuid).queryAsync(conn -> {
            Loaded out = new Loaded();
            try (PreparedStatement ps = conn.prepareStatement("SELECT dkey, found_at, world, x, y, z FROM " + discoveries + " WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.found.put(rs.getString(1), new Found(rs.getString(1), rs.getLong(2), rs.getString(3), rs.getInt(4), rs.getInt(5), rs.getInt(6)));
                    }
                }
            }
            try (PreparedStatement ps = conn.prepareStatement("SELECT page FROM " + codex + " WHERE uuid = ?")) {
                ps.setString(1, uuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.pages.add(rs.getString(1));
                    }
                }
            }
            return out;
        });
    }

    /** True when this call created the row; false when the player had the discovery already (possibly from another server). */
    public CompletableFuture<Boolean> addDiscovery(UUID uuid, Found f) {
        return db.transactionAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM " + discoveries + " WHERE uuid = ? AND dkey = ?")) {
                ps.setString(1, uuid.toString());
                ps.setString(2, f.key());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return false;
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + discoveries + " (uuid, dkey, found_at, world, x, y, z) VALUES (?,?,?,?,?,?,?)")) {
                DatabaseService.bind(ps, uuid.toString(), f.key(), f.at(), f.world(), f.x(), f.y(), f.z());
                ps.executeUpdate();
                return true;
            }
        });
    }

    public CompletableFuture<Integer> removeDiscovery(UUID uuid, String keyOrAll) {
        if (keyOrAll == null) {
            return db.updateAsync("DELETE FROM " + discoveries + " WHERE uuid = ?", uuid.toString())
                    .thenCombine(db.updateAsync("DELETE FROM " + codex + " WHERE uuid = ?", uuid.toString()), Integer::sum);
        }
        return db.updateAsync("DELETE FROM " + discoveries + " WHERE uuid = ? AND dkey = ?", uuid.toString(), keyOrAll);
    }

    /** True when this call recorded the page as completed (so the caller gives the reward). */
    public CompletableFuture<Boolean> completePage(UUID uuid, String page) {
        return db.transactionAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM " + codex + " WHERE uuid = ? AND page = ?")) {
                ps.setString(1, uuid.toString());
                ps.setString(2, page);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return false;
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + codex + " (uuid, page, completed_at) VALUES (?,?,?)")) {
                DatabaseService.bind(ps, uuid.toString(), page, System.currentTimeMillis());
                ps.executeUpdate();
                return true;
            }
        });
    }

    // ------------------------------------------------------------------ relics

    private static RelicRow readRelic(ResultSet rs) throws SQLException {
        String by = rs.getString(7);
        return new RelicRow(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getLong(6),
                by == null ? null : UUID.fromString(by), rs.getString(8), rs.getLong(9));
    }

    public CompletableFuture<List<RelicRow>> relics() {
        return db.selectAsync("SELECT relic_id, world, x, y, z, placement_id, claimed_by, claimed_name, claimed_at FROM " + relics, ExplorationStore::readRelic);
    }

    /** Binds a relic to a place if it has none yet. True when this call created the row. */
    public CompletableFuture<Boolean> bindRelic(String id, String world, int x, int y, int z, long placementId) {
        return db.transactionAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM " + relics + " WHERE relic_id = ?")) {
                ps.setString(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return false;
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + relics + " (relic_id, world, x, y, z, placement_id, claimed_at) VALUES (?,?,?,?,?,?,0)")) {
                DatabaseService.bind(ps, id, world, x, y, z, placementId);
                ps.executeUpdate();
                return true;
            }
        });
    }

    /** Takes the relic if nobody has it: one conditional UPDATE, so of any number of simultaneous callers exactly one gets true. */
    public CompletableFuture<Boolean> claimRelic(String id, UUID by, String name) {
        return db.updateAsync("UPDATE " + relics + " SET claimed_by = ?, claimed_name = ?, claimed_at = ? WHERE relic_id = ? AND claimed_by IS NULL",
                by.toString(), name, System.currentTimeMillis(), id).thenApply(n -> n > 0);
    }

    public CompletableFuture<Integer> unbindRelic(String id) {
        return db.updateAsync("DELETE FROM " + relics + " WHERE relic_id = ?", id);
    }

    public CompletableFuture<Integer> unbindUnclaimedOf(long placementId) {
        return db.updateAsync("DELETE FROM " + relics + " WHERE placement_id = ? AND claimed_by IS NULL", placementId);
    }

    /** Puts a claimed relic back on the shelf (admin). */
    public CompletableFuture<Integer> releaseRelic(String id) {
        return db.updateAsync("UPDATE " + relics + " SET claimed_by = NULL, claimed_name = NULL, claimed_at = 0 WHERE relic_id = ?", id);
    }
}
