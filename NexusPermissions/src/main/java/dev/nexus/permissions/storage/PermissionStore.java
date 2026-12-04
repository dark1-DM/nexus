package dev.nexus.permissions.storage;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.DatabaseType;
import dev.nexus.core.database.Migration;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.model.Track;
import dev.nexus.permissions.model.User;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Tables of NexusPermissions in the NexusCore database. Every method takes a connection, so callers decide the
 * thread and transaction (per-player work goes through {@code db.forPlayer(uuid)}).
 * <p>
 * The change log ({@code perm_changes}) is what keeps a network in sync: every write adds a row naming what changed,
 * and every server reads new rows every second or so and reloads just that group, user or track.
 */
public final class PermissionStore {

    public static final char GROUP = 'g';
    public static final char USER = 'u';
    public static final char TRACK = 't';
    public static final char ALL = 'a';

    /** A change log row. {@code instance} is the id of the server process that wrote it. */
    public record Change(long id, char kind, String target, String instance, long at) {
    }

    private final DatabaseService db;
    private final String groups;
    private final String users;
    private final String nodes;
    private final String tracks;
    private final String changes;

    public PermissionStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.groups = db.table("perm_groups");
        this.users = db.table("perm_users");
        this.nodes = db.table("perm_nodes");
        this.tracks = db.table("perm_tracks");
        this.changes = db.table("perm_changes");
        db.migrate("permissions", List.of(Migration.of(1, "groups, users, nodes, tracks and change log", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + groups + " (name VARCHAR(36) NOT NULL PRIMARY KEY, weight INT NOT NULL DEFAULT 0, "
                        + "display_name VARCHAR(128))",
                "CREATE TABLE IF NOT EXISTS " + users + " (uuid CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(16), "
                        + "primary_group VARCHAR(36))",
                "CREATE TABLE IF NOT EXISTS " + nodes + " (id " + d.type().autoIncrementPrimaryKey() + ", "
                        + "holder_type CHAR(1) NOT NULL, holder VARCHAR(36) NOT NULL, node_key VARCHAR(255) NOT NULL, "
                        + "node_value SMALLINT NOT NULL, server VARCHAR(64) NOT NULL, world VARCHAR(64) NOT NULL, "
                        + "expiry BIGINT NOT NULL DEFAULT 0)",
                "CREATE INDEX " + d.table("idx_perm_nodes_holder") + " ON " + nodes + " (holder_type, holder)",
                "CREATE INDEX " + d.table("idx_perm_nodes_expiry") + " ON " + nodes + " (expiry)",
                "CREATE TABLE IF NOT EXISTS " + tracks + " (name VARCHAR(36) NOT NULL PRIMARY KEY, group_list TEXT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + changes + " (id " + d.type().autoIncrementPrimaryKey() + ", "
                        + "kind CHAR(1) NOT NULL, target VARCHAR(64) NOT NULL, instance VARCHAR(36) NOT NULL, at BIGINT NOT NULL)"))));
    }

    public DatabaseService db() {
        return db;
    }

    // ---- groups ----

    public Map<String, Group> loadGroups(Connection c) throws SQLException {
        Map<String, List<PermNode>> nodesByGroup = loadNodes(c, GROUP, null);
        Map<String, Group> out = new LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT name, weight, display_name FROM " + groups + " ORDER BY name");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String name = rs.getString(1);
                out.put(name, new Group(name, rs.getInt(2), rs.getString(3), nodesByGroup.getOrDefault(name, List.of())));
            }
        }
        return out;
    }

    public Optional<Group> loadGroup(Connection c, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT name, weight, display_name FROM " + groups + " WHERE name = ?")) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new Group(rs.getString(1), rs.getInt(2), rs.getString(3),
                        loadNodes(c, GROUP, name).getOrDefault(name, List.of())));
            }
        }
    }

    /** Creates or updates a group's row (not its nodes). */
    public void saveGroup(Connection c, Group group) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(db.type().upsert(groups, List.of("name"),
                List.of("name", "weight", "display_name")))) {
            DatabaseService.bind(ps, group.name(), group.weight(), group.displayName());
            ps.executeUpdate();
        }
    }

    /** Deletes a group, its nodes, and every "group.<name>" parent node pointing at it. */
    public void deleteGroup(Connection c, String name) throws SQLException {
        update(c, "DELETE FROM " + groups + " WHERE name = ?", name);
        update(c, "DELETE FROM " + nodes + " WHERE holder_type = ? AND holder = ?", String.valueOf(GROUP), name);
        update(c, "DELETE FROM " + nodes + " WHERE node_key = ?", "group." + name);
    }

    /** UUIDs (as stored) of users with a parent node for this group. */
    public List<String> membersOf(Connection c, String group) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT DISTINCT holder FROM " + nodes
                + " WHERE holder_type = ? AND node_key = ? AND node_value = 1")) {
            DatabaseService.bind(ps, String.valueOf(USER), "group." + group);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
            }
        }
        return out;
    }

    // ---- users ----

    public Optional<User> loadUser(Connection c, UUID uuid) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT name, primary_group FROM " + users + " WHERE uuid = ?")) {
            ps.setString(1, uuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return Optional.empty();
                }
                return Optional.of(new User(uuid, rs.getString(1), rs.getString(2),
                        loadNodes(c, USER, uuid.toString()).getOrDefault(uuid.toString(), List.of())));
            }
        }
    }

    /** Every stored user with their nodes (exports). */
    public List<User> loadUsers(Connection c) throws SQLException {
        Map<String, List<PermNode>> nodesByUser = loadNodes(c, USER, null);
        List<User> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT uuid, name, primary_group FROM " + users + " ORDER BY uuid");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String id = rs.getString(1);
                UUID uuid;
                try {
                    uuid = UUID.fromString(id);
                } catch (IllegalArgumentException e) {
                    continue;
                }
                out.add(new User(uuid, rs.getString(2), rs.getString(3), nodesByUser.getOrDefault(id, List.of())));
            }
        }
        return out;
    }

    public Optional<UUID> findUser(Connection c, String name) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT uuid FROM " + users + " WHERE LOWER(name) = ?")) {
            ps.setString(1, name.toLowerCase(Locale.ROOT));
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(UUID.fromString(rs.getString(1))) : Optional.empty();
            }
        }
    }

    public void saveUser(Connection c, User user) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(db.type().upsert(users, List.of("uuid"),
                List.of("uuid", "name", "primary_group")))) {
            DatabaseService.bind(ps, user.uuid().toString(), user.name(), user.primaryGroup());
            ps.executeUpdate();
        }
    }

    // ---- nodes ----

    /** Adds a node, replacing a node with the same key and context. */
    public void setNode(Connection c, char holderType, String holder, PermNode node) throws SQLException {
        unsetNode(c, holderType, holder, node);
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + nodes
                + " (holder_type, holder, node_key, node_value, server, world, expiry) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            DatabaseService.bind(ps, String.valueOf(holderType), holder, node.key(), node.value() ? 1 : 0,
                    node.server(), node.world(), node.expiry());
            ps.executeUpdate();
        }
    }

    /** Removes the node with this key and context. */
    public int unsetNode(Connection c, char holderType, String holder, PermNode node) throws SQLException {
        return update(c, "DELETE FROM " + nodes + " WHERE holder_type = ? AND holder = ? AND node_key = ? AND server = ? AND world = ?",
                String.valueOf(holderType), holder, node.key(), node.server(), node.world());
    }

    /** Replaces every node of a holder (imports and "clear"). */
    public void replaceNodes(Connection c, char holderType, String holder, List<PermNode> list) throws SQLException {
        update(c, "DELETE FROM " + nodes + " WHERE holder_type = ? AND holder = ?", String.valueOf(holderType), holder);
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + nodes
                + " (holder_type, holder, node_key, node_value, server, world, expiry) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            for (PermNode n : list) {
                DatabaseService.bind(ps, String.valueOf(holderType), holder, n.key(), n.value() ? 1 : 0, n.server(), n.world(), n.expiry());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /** Deletes expired nodes; returns the holders that had one, as "g:name" / "u:uuid". */
    public List<String> purgeExpired(Connection c, long now) throws SQLException {
        List<String> holders = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT DISTINCT holder_type, holder FROM " + nodes
                + " WHERE expiry > 0 AND expiry <= ?")) {
            ps.setLong(1, now);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    holders.add(rs.getString(1) + ":" + rs.getString(2));
                }
            }
        }
        if (!holders.isEmpty()) {
            update(c, "DELETE FROM " + nodes + " WHERE expiry > 0 AND expiry <= ?", now);
        }
        return holders;
    }

    /** Every distinct permission key stored (for wildcard expansion). */
    public List<String> allKeys(Connection c) throws SQLException {
        List<String> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT DISTINCT node_key FROM " + nodes);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.add(rs.getString(1));
            }
        }
        return out;
    }

    private Map<String, List<PermNode>> loadNodes(Connection c, char holderType, String holder) throws SQLException {
        Map<String, List<PermNode>> out = new HashMap<>();
        String sql = "SELECT holder, node_key, node_value, server, world, expiry FROM " + nodes + " WHERE holder_type = ?"
                + (holder == null ? "" : " AND holder = ?") + " ORDER BY id";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setString(1, String.valueOf(holderType));
            if (holder != null) {
                ps.setString(2, holder);
            }
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.computeIfAbsent(rs.getString(1), k -> new ArrayList<>()).add(new PermNode(rs.getString(2),
                            rs.getInt(3) != 0, rs.getString(4), rs.getString(5), rs.getLong(6)));
                }
            }
        }
        return out;
    }

    // ---- tracks ----

    public Map<String, Track> loadTracks(Connection c) throws SQLException {
        Map<String, Track> out = new LinkedHashMap<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT name, group_list FROM " + tracks + " ORDER BY name");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                out.put(rs.getString(1), new Track(rs.getString(1), split(rs.getString(2))));
            }
        }
        return out;
    }

    public void saveTrack(Connection c, Track track) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(db.type().upsert(tracks, List.of("name"), List.of("name", "group_list")))) {
            DatabaseService.bind(ps, track.name(), String.join(",", track.groups()));
            ps.executeUpdate();
        }
    }

    public void deleteTrack(Connection c, String name) throws SQLException {
        update(c, "DELETE FROM " + tracks + " WHERE name = ?", name);
    }

    private static List<String> split(String list) {
        if (list == null || list.isBlank()) {
            return List.of();
        }
        return Arrays.stream(list.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
    }

    // ---- change log ----

    public void logChange(Connection c, char kind, String target, String instance) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + changes + " (kind, target, instance, at) VALUES (?, ?, ?, ?)")) {
            DatabaseService.bind(ps, String.valueOf(kind), target, instance, System.currentTimeMillis());
            ps.executeUpdate();
        }
    }

    public long latestChange(Connection c) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT MAX(id) FROM " + changes); ResultSet rs = ps.executeQuery()) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    public List<Change> changesAfter(Connection c, long after, int limit) throws SQLException {
        List<Change> out = new ArrayList<>();
        try (PreparedStatement ps = c.prepareStatement("SELECT id, kind, target, instance, at FROM " + changes
                + " WHERE id > ? ORDER BY id LIMIT " + Math.max(1, limit))) {
            ps.setLong(1, after);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    out.add(new Change(rs.getLong(1), rs.getString(2).charAt(0), rs.getString(3), rs.getString(4), rs.getLong(5)));
                }
            }
        }
        return out;
    }

    public int purgeChanges(Connection c, long olderThan) throws SQLException {
        return update(c, "DELETE FROM " + changes + " WHERE at < ?", olderThan);
    }

    public boolean isMysql() {
        return db.type() == DatabaseType.MYSQL;
    }

    private static int update(Connection c, String sql, Object... params) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            DatabaseService.bind(ps, params);
            return ps.executeUpdate();
        }
    }
}
