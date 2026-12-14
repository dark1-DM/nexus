package dev.nexus.mounts;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code mounts_owned}, {@code mounts_locks} (vanilla horses somebody locked) and {@code mounts_trust} (who may use whose locked horses). */
public final class MountStore {

    public record Lock(UUID entity, UUID owner) {
    }

    public static final class Everything {
        public final List<Lock> locks = new ArrayList<>();
        public final Map<UUID, Set<UUID>> trust = new HashMap<>();
    }

    private final DatabaseService db;
    private final String owned;
    private final String locks;
    private final String trust;

    public MountStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.owned = db.table("mounts_owned");
        this.locks = db.table("mounts_locks");
        this.trust = db.table("mounts_trust");
        db.migrate("mounts", List.of(Migration.of(1, "create mount tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + owned + " (id " + d.type().autoIncrementPrimaryKey() + ", owner CHAR(36) NOT NULL, kind VARCHAR(32) NOT NULL, "
                        + "name VARCHAR(32) NOT NULL, speed INT NOT NULL, jump INT NOT NULL, health INT NOT NULL, created_at BIGINT NOT NULL, downed_until BIGINT NOT NULL DEFAULT 0)",
                "CREATE INDEX idx_" + owned + "_owner ON " + owned + " (owner)",
                "CREATE TABLE IF NOT EXISTS " + locks + " (entity CHAR(36) NOT NULL PRIMARY KEY, owner CHAR(36) NOT NULL, created_at BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + trust + " (owner CHAR(36) NOT NULL, friend CHAR(36) NOT NULL, PRIMARY KEY (owner, friend))"))));
    }

    public CompletableFuture<List<MountData>> load(UUID owner) {
        return db.forPlayer(owner).queryAsync(c -> {
            List<MountData> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT id, kind, name, speed, jump, health, created_at, downed_until FROM " + owned + " WHERE owner = ? ORDER BY id")) {
                ps.setString(1, owner.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(new MountData(rs.getLong(1), owner, rs.getString(2), rs.getString(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getLong(7), rs.getLong(8)));
                    }
                }
            }
            return out;
        });
    }

    public CompletableFuture<Everything> loadShared() {
        return db.queryAsync(c -> {
            Everything out = new Everything();
            try (Statement st = c.createStatement()) {
                try (ResultSet rs = st.executeQuery("SELECT entity, owner FROM " + locks)) {
                    while (rs.next()) {
                        out.locks.add(new Lock(UUID.fromString(rs.getString(1)), UUID.fromString(rs.getString(2))));
                    }
                }
                try (ResultSet rs = st.executeQuery("SELECT owner, friend FROM " + trust)) {
                    while (rs.next()) {
                        out.trust.computeIfAbsent(UUID.fromString(rs.getString(1)), k -> new HashSet<>()).add(UUID.fromString(rs.getString(2)));
                    }
                }
            }
            return out;
        });
    }

    public CompletableFuture<Long> insert(MountData m) {
        return db.forPlayer(m.owner).queryAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + owned + " (owner, kind, name, speed, jump, health, created_at, downed_until) VALUES (?,?,?,?,?,?,?,?)",
                    Statement.RETURN_GENERATED_KEYS)) {
                DatabaseService.bind(ps, m.owner.toString(), m.kind, m.name, m.speed, m.jump, m.health, m.createdAt, m.downedUntil);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    return keys.next() ? keys.getLong(1) : 0L;
                }
            }
        });
    }

    public CompletableFuture<Void> save(MountData m) {
        return db.forPlayer(m.owner).runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + owned + " SET kind = ?, name = ?, speed = ?, jump = ?, health = ?, downed_until = ? WHERE id = ?")) {
                DatabaseService.bind(ps, m.kind, m.name, m.speed, m.jump, m.health, m.downedUntil, m.id);
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> delete(UUID owner, long id) {
        return db.forPlayer(owner).runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + owned + " WHERE id = ? AND owner = ?")) {
                DatabaseService.bind(ps, id, owner.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> addLock(UUID entity, UUID owner) {
        return db.forPlayer(owner).runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement(db.type().upsert(locks, List.of("entity"), List.of("entity", "owner", "created_at")))) {
                DatabaseService.bind(ps, entity.toString(), owner.toString(), System.currentTimeMillis());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> removeLock(UUID entity) {
        return db.runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + locks + " WHERE entity = ?")) {
                ps.setString(1, entity.toString());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> setTrust(UUID owner, UUID friend, boolean trusted) {
        return db.forPlayer(owner).runAsync(c -> {
            String sql = trusted ? db.type().upsert(trust, List.of("owner", "friend"), List.of("owner", "friend"))
                    : "DELETE FROM " + trust + " WHERE owner = ? AND friend = ?";
            try (PreparedStatement ps = c.prepareStatement(sql)) {
                DatabaseService.bind(ps, owner.toString(), friend.toString());
                ps.executeUpdate();
            }
        });
    }
}
