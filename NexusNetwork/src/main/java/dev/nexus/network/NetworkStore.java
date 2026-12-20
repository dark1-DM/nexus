package dev.nexus.network;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.DatabaseType;
import dev.nexus.core.database.Migration;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** All SQL of NexusNetwork: tables {@code network_servers}, {@code network_messages}, {@code network_locks}, {@code network_presence}, {@code network_transfers}. */
public final class NetworkStore {

    private final DatabaseService db;
    private final String servers;
    private final String messages;
    private final String locks;
    private final String presence;
    private final String transfers;

    /** True when other servers can use the same database (anything but SQLite). */
    public boolean shared() {
        return db.type() != dev.nexus.core.database.DatabaseType.SQLITE;
    }

    public NetworkStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.servers = db.table("network_servers");
        this.messages = db.table("network_messages");
        this.locks = db.table("network_locks");
        this.presence = db.table("network_presence");
        this.transfers = db.table("network_transfers");
        db.migrate("network", List.of(Migration.of(1, "create network tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + servers + " (id VARCHAR(32) NOT NULL PRIMARY KEY, server_group VARCHAR(32) NOT NULL, tags VARCHAR(255) NOT NULL, "
                        + "host VARCHAR(255) NOT NULL, port INT NOT NULL, maintenance INT NOT NULL, players INT NOT NULL, max_players INT NOT NULL, "
                        + "tps DOUBLE NOT NULL, version VARCHAR(64) NOT NULL, last_heartbeat BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + messages + " (id " + d.type().autoIncrementPrimaryKey() + ", from_server VARCHAR(32) NOT NULL, to_target VARCHAR(64) NOT NULL, "
                        + "channel VARCHAR(64) NOT NULL, payload TEXT NOT NULL, nonce VARCHAR(64) NOT NULL, reply_to VARCHAR(64) NOT NULL, "
                        + "created_at BIGINT NOT NULL, signature VARCHAR(80) NOT NULL)",
                "CREATE INDEX " + d.table("idx_network_messages_time") + " ON " + messages + " (created_at)",
                "CREATE TABLE IF NOT EXISTS " + locks + " (name VARCHAR(100) NOT NULL PRIMARY KEY, owner VARCHAR(64) NOT NULL, expires_at BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + presence + " (player CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(32) NOT NULL, server VARCHAR(32) NOT NULL, since BIGINT NOT NULL)",
                "CREATE INDEX " + d.table("idx_network_presence_server") + " ON " + presence + " (server)",
                "CREATE TABLE IF NOT EXISTS " + transfers + " (player CHAR(36) NOT NULL PRIMARY KEY, from_server VARCHAR(32) NOT NULL, to_server VARCHAR(32) NOT NULL, expires_at BIGINT NOT NULL)"))));
    }

    /** The database's own clock in milliseconds, so servers with different clocks agree on lock expiry. */
    public long dbNow() throws SQLException {
        return db.query(this::dbNow);
    }

    private long dbNow(Connection c) throws SQLException {
        String sql = db.type() == DatabaseType.MYSQL ? "SELECT CAST(UNIX_TIMESTAMP(NOW(3)) * 1000 AS SIGNED)"
                : "SELECT CAST((julianday('now') - 2440587.5) * 86400000 AS INTEGER)";
        try (var st = c.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    // ------------------------------------------------------------------ registry

    public void heartbeat(ServerInfo s) throws SQLException {
        db.update(db.type().upsert(servers, List.of("id"), List.of("id", "server_group", "tags", "host", "port", "maintenance", "players",
                "max_players", "tps", "version", "last_heartbeat")), s.id(), s.group(), String.join(",", s.tags()), s.host(), s.port(),
                s.maintenance() ? 1 : 0, s.players(), s.maxPlayers(), s.tps(), s.version(), s.lastHeartbeat());
    }

    public List<ServerInfo> servers(long now, long staleMillis) throws SQLException {
        return db.select("SELECT id, server_group, tags, host, port, maintenance, players, max_players, tps, version, last_heartbeat FROM " + servers + " ORDER BY id",
                rs -> new ServerInfo(rs.getString(1), rs.getString(2), tags(rs.getString(3)), rs.getString(4), rs.getInt(5), rs.getInt(6) == 1,
                        rs.getInt(7), rs.getInt(8), rs.getDouble(9), rs.getString(10), rs.getLong(11), now - rs.getLong(11) <= staleMillis));
    }

    public Optional<ServerInfo> server(String id, long now, long staleMillis) throws SQLException {
        return servers(now, staleMillis).stream().filter(s -> s.id().equals(id)).findFirst();
    }

    public int setMaintenance(String id, boolean on) throws SQLException {
        return db.update("UPDATE " + servers + " SET maintenance = ? WHERE id = ?", on ? 1 : 0, id);
    }

    public void removeServer(String id) throws SQLException {
        db.update("DELETE FROM " + servers + " WHERE id = ?", id);
    }

    private static java.util.Set<String> tags(String csv) {
        return csv.isEmpty() ? java.util.Set.of() : new HashSet<>(Arrays.asList(csv.split(",")));
    }

    // ------------------------------------------------------------------ messages

    public long insert(Message m) throws SQLException {
        return db.transaction(c -> {
            try (var st = c.prepareStatement("INSERT INTO " + messages + " (from_server, to_target, channel, payload, nonce, reply_to, created_at, signature) VALUES (?,?,?,?,?,?,?,?)",
                    java.sql.Statement.RETURN_GENERATED_KEYS)) {
                st.setString(1, m.from());
                st.setString(2, m.to());
                st.setString(3, m.channel());
                st.setString(4, m.payload());
                st.setString(5, m.nonce());
                st.setString(6, m.replyTo());
                st.setLong(7, m.createdAt());
                st.setString(8, m.signature());
                st.executeUpdate();
                try (var keys = st.getGeneratedKeys()) {
                    keys.next();
                    return keys.getLong(1);
                }
            }
        });
    }

    public long maxMessageId() throws SQLException {
        return db.selectOne("SELECT COALESCE(MAX(id), 0) FROM " + messages, rs -> rs.getLong(1)).orElse(0L);
    }

    /** Messages after {@code afterId} meant for this server (its id, everyone, or its group), oldest first. */
    public List<Message> messagesFor(long afterId, String serverId, String group, int limit) throws SQLException {
        return db.select("SELECT id, from_server, to_target, channel, payload, nonce, reply_to, created_at, signature FROM " + messages
                + " WHERE id > ? AND from_server <> ? AND (to_target = ? OR to_target = '*' OR to_target = ?) ORDER BY id ASC LIMIT " + limit,
                rs -> new Message(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6),
                        rs.getString(7), rs.getLong(8), rs.getString(9)), afterId, serverId, serverId, "group:" + group);
    }

    public int purgeMessages(long olderThan) throws SQLException {
        return db.update("DELETE FROM " + messages + " WHERE created_at < ?", olderThan);
    }

    // ------------------------------------------------------------------ locks

    /** Takes or renews a lease. True when {@code owner} holds the lock afterwards. Uses the database clock. */
    public boolean acquire(String name, String owner, long ttlMillis) throws SQLException {
        return db.transaction(c -> {
            long now = dbNow(c);
            try (var st = c.prepareStatement("UPDATE " + locks + " SET owner = ?, expires_at = ? WHERE name = ? AND (owner = ? OR expires_at < ?)")) {
                st.setString(1, owner);
                st.setLong(2, now + ttlMillis);
                st.setString(3, name);
                st.setString(4, owner);
                st.setLong(5, now);
                if (st.executeUpdate() > 0) {
                    return true;
                }
            }
            try (var st = c.prepareStatement("INSERT INTO " + locks + " (name, owner, expires_at) VALUES (?,?,?)")) {
                st.setString(1, name);
                st.setString(2, owner);
                st.setLong(3, now + ttlMillis);
                st.executeUpdate();
                return true;
            } catch (SQLException e) {
                if (isDuplicate(e)) {
                    return false;
                }
                throw e;
            }
        });
    }

    public boolean release(String name, String owner) throws SQLException {
        return db.update("DELETE FROM " + locks + " WHERE name = ? AND owner = ?", name, owner) > 0;
    }

    /** Releases whatever holds a lock (admin). */
    public boolean forceRelease(String name) throws SQLException {
        return db.update("DELETE FROM " + locks + " WHERE name = ?", name) > 0;
    }

    public record LockInfo(String name, String owner, long expiresAt, boolean expired) {
    }

    public List<LockInfo> locks() throws SQLException {
        long now = dbNow();
        return db.select("SELECT name, owner, expires_at FROM " + locks + " ORDER BY name", rs -> new LockInfo(rs.getString(1), rs.getString(2),
                rs.getLong(3), rs.getLong(3) < now));
    }

    // ------------------------------------------------------------------ presence

    public void setPresent(UUID player, String name, String server) throws SQLException {
        db.update(db.type().upsert(presence, List.of("player"), List.of("player", "name", "server", "since")), player.toString(), name, server,
                System.currentTimeMillis());
    }

    /** Removes the entry only if it still points at this server (a fast move to another server must not be erased). */
    public void setAbsent(UUID player, String server) throws SQLException {
        db.update("DELETE FROM " + presence + " WHERE player = ? AND server = ?", player.toString(), server);
    }

    public void clearServer(String server) throws SQLException {
        db.update("DELETE FROM " + presence + " WHERE server = ?", server);
    }

    public record Presence(UUID player, String name, String server, long since) {
    }

    public Optional<Presence> find(String nameOrUuid) throws SQLException {
        return db.selectOne("SELECT player, name, server, since FROM " + presence + " WHERE player = ? OR LOWER(name) = LOWER(?)",
                rs -> new Presence(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getLong(4)), nameOrUuid, nameOrUuid);
    }

    public List<Presence> online() throws SQLException {
        return db.select("SELECT player, name, server, since FROM " + presence + " ORDER BY name",
                rs -> new Presence(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getString(3), rs.getLong(4)));
    }

    // ------------------------------------------------------------------ transfers

    public void startTransfer(UUID player, String from, String to, long expiresAt) throws SQLException {
        db.update(db.type().upsert(transfers, List.of("player"), List.of("player", "from_server", "to_server", "expires_at")),
                player.toString(), from, to, expiresAt);
    }

    /** Takes the pending transfer to {@code server} for the player, if any and not expired. */
    public Optional<String> consumeTransfer(UUID player, String server, long now) throws SQLException {
        return db.transaction(c -> {
            String from = null;
            try (var st = c.prepareStatement("SELECT from_server, expires_at FROM " + transfers + " WHERE player = ? AND to_server = ?")) {
                st.setString(1, player.toString());
                st.setString(2, server);
                try (var rs = st.executeQuery()) {
                    if (rs.next() && rs.getLong(2) >= now) {
                        from = rs.getString(1);
                    }
                }
            }
            try (var st = c.prepareStatement("DELETE FROM " + transfers + " WHERE player = ? AND to_server = ?")) {
                st.setString(1, player.toString());
                st.setString(2, server);
                st.executeUpdate();
            }
            return Optional.ofNullable(from);
        });
    }

    private static boolean isDuplicate(SQLException e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof SQLException s && ("23000".equals(s.getSQLState()) || "23505".equals(s.getSQLState())
                    || s.getErrorCode() == 1062 || s.getErrorCode() == 19 || s.getErrorCode() == 2067)) {
                return true;
            }
        }
        return false;
    }

    /** For tests: how many rows the outbox holds. */
    public int messageCount() throws SQLException {
        return db.selectOne("SELECT COUNT(*) FROM " + messages, rs -> rs.getInt(1)).orElse(0);
    }
}
