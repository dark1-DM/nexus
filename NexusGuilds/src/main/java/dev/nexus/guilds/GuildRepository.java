package dev.nexus.guilds;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import dev.nexus.core.util.StoredLocation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Guild storage in the shared Nexus database: tables {@code guilds}, {@code guild_members} and {@code guild_log}. */
public final class GuildRepository {

    /** One line of a guild's history. */
    public record LogEntry(long at, String actor, String text) {
    }

    private final DatabaseService db;
    private final String guilds;
    private final String members;
    private final String log;
    private volatile java.util.function.Consumer<UUID> changeListener = id -> { };

    /** Called after every successful write with the guild id, or null when only a player is known. Used to tell other servers. */
    public void onChange(java.util.function.Consumer<UUID> listener) {
        this.changeListener = listener == null ? id -> { } : listener;
    }

    private <T> CompletableFuture<T> changed(CompletableFuture<T> f, UUID guild) {
        return f.thenApply(r -> {
            changeListener.accept(guild);
            return r;
        });
    }

    public GuildRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.guilds = db.table("guilds");
        this.members = db.table("guild_members");
        this.log = db.table("guild_log");
        db.migrate("guilds", List.of(Migration.of(1, "create guild tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + guilds + " ("
                        + "id CHAR(36) NOT NULL PRIMARY KEY, "
                        + "name VARCHAR(32) NOT NULL, "
                        + "name_key VARCHAR(32) NOT NULL, "
                        + "tag VARCHAR(16) NOT NULL, "
                        + "description VARCHAR(255) NOT NULL, "
                        + "motd VARCHAR(255) NOT NULL, "
                        + "level INT NOT NULL, "
                        + "bank DOUBLE NOT NULL, "
                        + "open INT NOT NULL, "
                        + "friendly_fire INT NOT NULL, "
                        + "home_world VARCHAR(64), home_x DOUBLE, home_y DOUBLE, home_z DOUBLE, home_yaw FLOAT, home_pitch FLOAT, "
                        + "created_at BIGINT NOT NULL)",
                "CREATE UNIQUE INDEX " + d.table("idx_guilds_name_key") + " ON " + guilds + " (name_key)",
                "CREATE TABLE IF NOT EXISTS " + members + " ("
                        + "player CHAR(36) NOT NULL PRIMARY KEY, "
                        + "guild_id CHAR(36) NOT NULL, "
                        + "name VARCHAR(32) NOT NULL, "
                        + "member_rank VARCHAR(16) NOT NULL, "
                        + "joined_at BIGINT NOT NULL, "
                        + "contributed DOUBLE NOT NULL)",
                "CREATE INDEX " + d.table("idx_guild_members_guild") + " ON " + members + " (guild_id)",
                "CREATE TABLE IF NOT EXISTS " + log + " ("
                        + "id " + d.type().autoIncrementPrimaryKey() + ", "
                        + "guild_id CHAR(36) NOT NULL, "
                        + "ts BIGINT NOT NULL, "
                        + "actor VARCHAR(32) NOT NULL, "
                        + "text VARCHAR(255) NOT NULL)",
                "CREATE INDEX " + d.table("idx_guild_log_guild") + " ON " + log + " (guild_id)"))));
    }

    /** Loads every guild with its members (blocking; runs once at start-up). */
    public List<Guild> loadAll() throws SQLException {
        List<Guild> out = new ArrayList<>();
        for (Guild g : db.select("SELECT * FROM " + guilds + " ORDER BY created_at", GuildRepository::map)) {
            out.add(g);
        }
        java.util.Map<UUID, Guild> byId = new java.util.HashMap<>();
        out.forEach(g -> byId.put(g.id(), g));
        db.select("SELECT * FROM " + members, rs -> {
            Guild g = byId.get(UUID.fromString(rs.getString("guild_id")));
            if (g != null) {
                g.put(new Guild.Member(UUID.fromString(rs.getString("player")), rs.getString("name"),
                        GuildRank.parse(rs.getString("member_rank"), GuildRank.MEMBER), rs.getLong("joined_at"), rs.getDouble("contributed")));
            }
            return null;
        });
        return out;
    }

    private static Guild map(ResultSet rs) throws SQLException {
        String world = rs.getString("home_world");
        StoredLocation home = world == null ? null : new StoredLocation(world, rs.getDouble("home_x"), rs.getDouble("home_y"),
                rs.getDouble("home_z"), rs.getFloat("home_yaw"), rs.getFloat("home_pitch"));
        return new Guild(UUID.fromString(rs.getString("id")), rs.getString("name"), rs.getString("tag"),
                rs.getString("description"), rs.getString("motd"), rs.getInt("level"), rs.getDouble("bank"),
                rs.getInt("open") != 0, rs.getInt("friendly_fire") != 0, home, rs.getLong("created_at"));
    }

    /** Inserts a new guild and its leader in one transaction. Fails (exception) when the name is taken. */
    public CompletableFuture<Void> insert(Guild guild, Guild.Member leader) {
        return changed(insert0(guild, leader), guild.id());
    }

    private CompletableFuture<Void> insert0(Guild guild, Guild.Member leader) {
        return db.transactionAsync(c -> {
            try (var ps = c.prepareStatement("INSERT INTO " + guilds + " (id, name, name_key, tag, description, motd, level, bank, open, "
                    + "friendly_fire, created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)")) {
                DatabaseService.bind(ps, guild.id(), guild.name(), guild.key(), guild.tag(), guild.description(), guild.motd(),
                        guild.level(), guild.bank(), guild.open() ? 1 : 0, guild.friendlyFire() ? 1 : 0, guild.createdAt());
                ps.executeUpdate();
            }
            try (var ps = c.prepareStatement("INSERT INTO " + members + " (player, guild_id, name, member_rank, joined_at, contributed) VALUES (?,?,?,?,?,?)")) {
                DatabaseService.bind(ps, leader.id(), guild.id(), leader.name(), leader.rank().id(), leader.joinedAt(), 0.0);
                ps.executeUpdate();
            }
            return null;
        });
    }

    public CompletableFuture<Void> deleteGuild(UUID id) {
        return changed(deleteGuild0(id), id);
    }

    private CompletableFuture<Void> deleteGuild0(UUID id) {
        return db.transactionAsync(c -> {
            for (String sql : List.of("DELETE FROM " + members + " WHERE guild_id = ?", "DELETE FROM " + log + " WHERE guild_id = ?",
                    "DELETE FROM " + guilds + " WHERE id = ?")) {
                try (var ps = c.prepareStatement(sql)) {
                    DatabaseService.bind(ps, id.toString());
                    ps.executeUpdate();
                }
            }
            return null;
        });
    }

    public CompletableFuture<Integer> addMember(UUID guild, Guild.Member m) {
        return changed(addMember0(guild, m), guild);
    }

    private CompletableFuture<Integer> addMember0(UUID guild, Guild.Member m) {
        String sql = db.type().upsert(members, List.of("player"), List.of("player", "guild_id", "name", "member_rank", "joined_at", "contributed"));
        return db.updateAsync(sql, m.id(), guild, m.name(), m.rank().id(), m.joinedAt(), m.contributed());
    }

    public CompletableFuture<Integer> removeMember(UUID player) {
        return changed(removeMember0(player), null);
    }

    private CompletableFuture<Integer> removeMember0(UUID player) {
        return db.updateAsync("DELETE FROM " + members + " WHERE player = ?", player);
    }

    public CompletableFuture<Integer> setRank(UUID player, GuildRank rank) {
        return changed(setRank0(player, rank), null);
    }

    private CompletableFuture<Integer> setRank0(UUID player, GuildRank rank) {
        return db.updateAsync("UPDATE " + members + " SET member_rank = ? WHERE player = ?", rank.id(), player);
    }

    public CompletableFuture<Integer> setMemberName(UUID player, String name) {
        return changed(setMemberName0(player, name), null);
    }

    private CompletableFuture<Integer> setMemberName0(UUID player, String name) {
        return db.updateAsync("UPDATE " + members + " SET name = ? WHERE player = ?", name, player);
    }

    public CompletableFuture<Integer> addContribution(UUID player, double amount) {
        return changed(addContribution0(player, amount), null);
    }

    private CompletableFuture<Integer> addContribution0(UUID player, double amount) {
        return db.updateAsync("UPDATE " + members + " SET contributed = contributed + ? WHERE player = ?", amount, player);
    }

    public CompletableFuture<Integer> updateText(UUID guild, String column, String value) {
        return changed(updateText0(guild, column, value), guild);
    }

    private CompletableFuture<Integer> updateText0(UUID guild, String column, String value) {
        if (!List.of("name", "tag", "description", "motd").contains(column)) {
            throw new IllegalArgumentException(column);
        }
        String extra = column.equals("name") ? ", name_key = ?" : "";
        return column.equals("name")
                ? db.updateAsync("UPDATE " + guilds + " SET name = ?" + extra + " WHERE id = ?", value, Guild.key(value), guild)
                : db.updateAsync("UPDATE " + guilds + " SET " + column + " = ? WHERE id = ?", value, guild);
    }

    public CompletableFuture<Integer> setFlags(UUID guild, boolean open, boolean friendlyFire) {
        return changed(setFlags0(guild, open, friendlyFire), guild);
    }

    private CompletableFuture<Integer> setFlags0(UUID guild, boolean open, boolean friendlyFire) {
        return db.updateAsync("UPDATE " + guilds + " SET open = ?, friendly_fire = ? WHERE id = ?", open ? 1 : 0, friendlyFire ? 1 : 0, guild);
    }

    public CompletableFuture<Integer> setLevel(UUID guild, int level) {
        return changed(setLevel0(guild, level), guild);
    }

    private CompletableFuture<Integer> setLevel0(UUID guild, int level) {
        return db.updateAsync("UPDATE " + guilds + " SET level = ? WHERE id = ?", level, guild);
    }

    public CompletableFuture<Integer> setHome(UUID guild, StoredLocation l) {
        return changed(setHome0(guild, l), guild);
    }

    private CompletableFuture<Integer> setHome0(UUID guild, StoredLocation l) {
        return db.updateAsync("UPDATE " + guilds + " SET home_world = ?, home_x = ?, home_y = ?, home_z = ?, home_yaw = ?, home_pitch = ? WHERE id = ?",
                l.world(), l.x(), l.y(), l.z(), l.yaw(), l.pitch(), guild);
    }

    /**
     * Adds {@code delta} to the bank. A negative delta only applies when the balance covers it, a positive one only
     * when the result stays within {@code max} (0 = no limit), so quick repeated requests can't get past either rule.
     * The result is the number of rows changed (0 = refused).
     */
    public CompletableFuture<Integer> bankDelta(UUID guild, double delta, double max) {
        return changed(bankDelta0(guild, delta, max), guild);
    }

    private CompletableFuture<Integer> bankDelta0(UUID guild, double delta, double max) {
        if (delta >= 0) {
            return max > 0
                    ? db.updateAsync("UPDATE " + guilds + " SET bank = bank + ? WHERE id = ? AND bank + ? <= ?", delta, guild, delta, max)
                    : db.updateAsync("UPDATE " + guilds + " SET bank = bank + ? WHERE id = ?", delta, guild);
        }
        return db.updateAsync("UPDATE " + guilds + " SET bank = bank + ? WHERE id = ? AND bank >= ?", delta, guild, -delta);
    }

    public CompletableFuture<Double> bank(UUID guild) {
        return db.selectOneAsync("SELECT bank FROM " + guilds + " WHERE id = ?", rs -> rs.getDouble(1), guild)
                .thenApply(o -> o.orElse(0.0));
    }

    /** Adds a history line and trims the guild's history to {@code keep} lines, in one transaction. */
    public CompletableFuture<Void> log(UUID guild, String actor, String text, int keep) {
        return db.transactionAsync(c -> {
            try (var ps = c.prepareStatement("INSERT INTO " + log + " (guild_id, ts, actor, text) VALUES (?,?,?,?)")) {
                DatabaseService.bind(ps, guild.toString(), System.currentTimeMillis(), actor, text.length() > 250 ? text.substring(0, 250) : text);
                ps.executeUpdate();
            }
            try (var ps = c.prepareStatement("DELETE FROM " + log + " WHERE guild_id = ? AND id NOT IN (SELECT id FROM (SELECT id FROM "
                    + log + " WHERE guild_id = ? ORDER BY id DESC LIMIT " + Math.max(5, keep) + ") x)")) {
                DatabaseService.bind(ps, guild.toString(), guild.toString());
                ps.executeUpdate();
            }
            return null;
        });
    }

    public CompletableFuture<List<LogEntry>> recentLog(UUID guild, int limit) {
        return db.selectAsync("SELECT ts, actor, text FROM " + log + " WHERE guild_id = ? ORDER BY id DESC LIMIT " + Math.max(1, limit),
                rs -> new LogEntry(rs.getLong(1), rs.getString(2), rs.getString(3)), guild);
    }
}
