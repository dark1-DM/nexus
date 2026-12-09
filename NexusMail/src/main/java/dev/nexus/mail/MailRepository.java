package dev.nexus.mail;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import dev.nexus.core.util.ItemSerializer;
import org.bukkit.inventory.ItemStack;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Mail storage in the shared Nexus database: tables {@code mail} and {@code mail_blocks}. */
public final class MailRepository {

    /** Result of {@link #insert}. */
    public enum InsertResult { OK, BLOCKED, FULL }

    /** The outcome of an insert: the result and (for OK) the stored mail. */
    public record Inserted(InsertResult result, Mail mail) {
    }

    private static final String SEPARATOR = "|";

    private final DatabaseService db;
    private final String mail;
    private final String blocks;

    public MailRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.mail = db.table("mail");
        this.blocks = db.table("mail_blocks");
        db.migrate("mail", List.of(Migration.of(1, "create mail tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + mail + " ("
                        + "id " + d.type().autoIncrementPrimaryKey() + ", "
                        + "recipient CHAR(36) NOT NULL, "
                        + "sender CHAR(36), "
                        + "sender_name VARCHAR(32) NOT NULL, "
                        + "message VARCHAR(600) NOT NULL, "
                        + "money DOUBLE NOT NULL, "
                        + "items MEDIUMTEXT NOT NULL, "
                        + "sent_at BIGINT NOT NULL, "
                        + "expires_at BIGINT NOT NULL, "
                        + "read_at BIGINT NOT NULL, "
                        + "claimed INT NOT NULL, "
                        + "returned INT NOT NULL)",
                "CREATE INDEX " + d.table("idx_mail_recipient") + " ON " + mail + " (recipient)",
                "CREATE INDEX " + d.table("idx_mail_expires") + " ON " + mail + " (expires_at)",
                "CREATE TABLE IF NOT EXISTS " + blocks + " ("
                        + "owner CHAR(36) NOT NULL, "
                        + "blocked CHAR(36) NOT NULL, "
                        + "blocked_name VARCHAR(32) NOT NULL, "
                        + "PRIMARY KEY (owner, blocked))"))));
    }

    static String encode(List<ItemStack> items) {
        List<String> parts = new ArrayList<>();
        for (ItemStack item : items) {
            parts.add(ItemSerializer.toBase64(item));
        }
        return String.join(SEPARATOR, parts);
    }

    static List<ItemStack> decode(String text) {
        List<ItemStack> out = new ArrayList<>();
        if (text == null || text.isEmpty()) {
            return out;
        }
        for (String part : text.split("\\|")) {
            ItemStack item = ItemSerializer.fromBase64(part);
            if (item != null) {
                out.add(item);
            }
        }
        return out;
    }

    private static Mail map(ResultSet rs) throws SQLException {
        String sender = rs.getString("sender");
        return new Mail(rs.getLong("id"), UUID.fromString(rs.getString("recipient")), sender == null ? null : UUID.fromString(sender),
                rs.getString("sender_name"), rs.getString("message"), rs.getDouble("money"), decode(rs.getString("items")),
                rs.getLong("sent_at"), rs.getLong("expires_at"), rs.getLong("read_at"), rs.getInt("claimed") != 0, rs.getInt("returned") != 0);
    }

    private long insertRow(Connection c, Mail m) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + mail + " (recipient, sender, sender_name, message, money, items, "
                + "sent_at, expires_at, read_at, claimed, returned) VALUES (?,?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
            DatabaseService.bind(ps, m.recipient().toString(), m.sender() == null ? null : m.sender().toString(), m.senderName(),
                    m.message(), m.money(), encode(m.items()), m.sentAt(), m.expiresAt(), m.readAt(), m.claimed() ? 1 : 0, m.returned() ? 1 : 0);
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                return keys.next() ? keys.getLong(1) : 0;
            }
        }
    }

    private static Mail withId(Mail m, long id) {
        return new Mail(id, m.recipient(), m.sender(), m.senderName(), m.message(), m.money(), m.items(), m.sentAt(), m.expiresAt(),
                m.readAt(), m.claimed(), m.returned());
    }

    /**
     * Stores a mail. For player mail ({@code checkLimits}) the recipient's block list and inbox limit are checked in the
     * same transaction, so quick repeated sends can't get past the limit.
     */
    public CompletableFuture<Inserted> insert(Mail m, boolean checkLimits, int inboxLimit) {
        return db.forPlayer(m.recipient()).transactionAsync(c -> {
            if (checkLimits) {
                if (m.sender() != null) {
                    try (PreparedStatement ps = c.prepareStatement("SELECT 1 FROM " + blocks + " WHERE owner = ? AND blocked = ?")) {
                        DatabaseService.bind(ps, m.recipient().toString(), m.sender().toString());
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next()) {
                                return new Inserted(InsertResult.BLOCKED, null);
                            }
                        }
                    }
                }
                try (PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM " + mail + " WHERE recipient = ?")) {
                    DatabaseService.bind(ps, m.recipient().toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next() && rs.getInt(1) >= inboxLimit) {
                            return new Inserted(InsertResult.FULL, null);
                        }
                    }
                }
            }
            return new Inserted(InsertResult.OK, withId(m, insertRow(c, m)));
        });
    }

    /** Stores the same message for many recipients (staff announcements) in one transaction. */
    public CompletableFuture<Integer> insertMany(List<Mail> mails) {
        return db.transactionAsync(c -> {
            for (Mail m : mails) {
                insertRow(c, m);
            }
            return mails.size();
        });
    }

    public CompletableFuture<List<Mail>> inbox(UUID recipient) {
        return db.forPlayer(recipient).selectAsync("SELECT * FROM " + mail + " WHERE recipient = ? ORDER BY sent_at DESC, id DESC",
                MailRepository::map, recipient.toString());
    }

    public CompletableFuture<Integer> markRead(long id, UUID recipient, long time) {
        return db.forPlayer(recipient).updateAsync("UPDATE " + mail + " SET read_at = ? WHERE id = ? AND recipient = ? AND read_at = 0",
                time, id, recipient.toString());
    }

    /** Sets the claimed flag; returns 1 only for the first caller, so attachments are handed out once. */
    public CompletableFuture<Integer> claim(long id, UUID recipient, long time) {
        return db.forPlayer(recipient).updateAsync("UPDATE " + mail + " SET claimed = 1, read_at = CASE WHEN read_at = 0 THEN ? ELSE read_at END "
                + "WHERE id = ? AND recipient = ? AND claimed = 0", time, id, recipient.toString());
    }

    public CompletableFuture<Integer> unclaim(long id, UUID recipient) {
        return db.forPlayer(recipient).updateAsync("UPDATE " + mail + " SET claimed = 0 WHERE id = ? AND recipient = ?", id, recipient.toString());
    }

    public CompletableFuture<Integer> delete(long id, UUID recipient) {
        return db.forPlayer(recipient).updateAsync("DELETE FROM " + mail + " WHERE id = ? AND recipient = ?", id, recipient.toString());
    }

    /** Deletes read mails that have nothing left to claim. Returns how many. */
    public CompletableFuture<Integer> deleteFinished(UUID recipient) {
        return db.forPlayer(recipient).updateAsync("DELETE FROM " + mail + " WHERE recipient = ? AND read_at > 0 AND "
                + "(claimed = 1 OR (money <= 0 AND items = ''))", recipient.toString());
    }

    // ---- block list

    public CompletableFuture<List<UUID>> blocked(UUID owner) {
        return db.forPlayer(owner).selectAsync("SELECT blocked FROM " + blocks + " WHERE owner = ?",
                rs -> UUID.fromString(rs.getString(1)), owner.toString());
    }

    public CompletableFuture<List<String[]>> blockedWithNames(UUID owner) {
        return db.forPlayer(owner).selectAsync("SELECT blocked, blocked_name FROM " + blocks + " WHERE owner = ? ORDER BY blocked_name",
                rs -> new String[]{rs.getString(1), rs.getString(2)}, owner.toString());
    }

    public CompletableFuture<Integer> block(UUID owner, UUID blocked, String name) {
        String sql = db.type().upsert(blocks, List.of("owner", "blocked"), List.of("owner", "blocked", "blocked_name"));
        return db.forPlayer(owner).updateAsync(sql, owner.toString(), blocked.toString(), name);
    }

    public CompletableFuture<Integer> unblock(UUID owner, UUID blocked) {
        return db.forPlayer(owner).updateAsync("DELETE FROM " + blocks + " WHERE owner = ? AND blocked = ?", owner.toString(), blocked.toString());
    }

    // ---- expiry

    /** Result of an expiry run. */
    public record Purged(int deleted, int returned) {
    }

    /**
     * Removes expired mail. Expired mail with unclaimed attachments goes back to its sender as a new mail (when
     * {@code returnDays} &gt;= 0 and the sender is a player) instead of being lost; returned mail that expires is deleted.
     */
    public CompletableFuture<Purged> purgeExpired(long now, boolean returnToSender, int returnDays, String systemName) {
        return db.transactionAsync(c -> {
            List<Mail> expired = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT * FROM " + mail + " WHERE expires_at > 0 AND expires_at < ?")) {
                DatabaseService.bind(ps, now);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        expired.add(map(rs));
                    }
                }
            }
            int deleted = 0;
            int returned = 0;
            for (Mail m : expired) {
                if (returnToSender && m.hasUnclaimed() && !m.returned() && m.sender() != null) {
                    long until = returnDays > 0 ? now + returnDays * 86_400_000L : 0;
                    insertRow(c, new Mail(0, m.sender(), null, systemName, "Returned (not collected): " + m.message(), m.money(), m.items(),
                            now, until, 0, false, true));
                    returned++;
                }
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + mail + " WHERE id = ?")) {
                    DatabaseService.bind(ps, m.id());
                    ps.executeUpdate();
                }
                deleted++;
            }
            return new Purged(deleted, returned);
        });
    }
}
