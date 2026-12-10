package dev.nexus.notifications;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** Tables {@code notifications} (inbox and offline queue) and {@code notifications_prefs}. */
public final class NotificationStore {

    private final DatabaseService db;
    private final String notes;
    private final String prefs;

    public NotificationStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.notes = db.table("notifications");
        this.prefs = db.table("notifications_prefs");
        db.migrate("notifications", List.of(Migration.of(1, "create notification tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + notes + " ("
                        + "id " + d.type().autoIncrementPrimaryKey() + ", "
                        + "recipient CHAR(36) NOT NULL, "
                        + "category VARCHAR(32) NOT NULL, "
                        + "text VARCHAR(1000) NOT NULL, "
                        + "priority INT NOT NULL, "
                        + "created_at BIGINT NOT NULL, "
                        + "read_at BIGINT NOT NULL, "
                        + "cnt INT NOT NULL, "
                        + "delivered INT NOT NULL)",
                "CREATE INDEX " + d.table("idx_notifications_recipient") + " ON " + notes + " (recipient, id)",
                "CREATE TABLE IF NOT EXISTS " + prefs + " ("
                        + "player CHAR(36) NOT NULL, "
                        + "pref_key VARCHAR(64) NOT NULL, "
                        + "pref_value VARCHAR(64) NOT NULL, "
                        + "PRIMARY KEY (player, pref_key))"))));
    }

    /** Stores a notification and trims the player's rows to {@code keep}: delivered ones first, never an undelivered one over {@code pendingCap}. */
    public CompletableFuture<Long> insert(Notification n, int keepDelivered, int pendingCap) {
        return db.transactionAsync(c -> {
            long id;
            try (var st = c.prepareStatement("INSERT INTO " + notes + " (recipient, category, text, priority, created_at, read_at, cnt, delivered) VALUES (?,?,?,?,?,?,?,?)",
                    java.sql.Statement.RETURN_GENERATED_KEYS)) {
                st.setString(1, n.recipient().toString());
                st.setString(2, n.category());
                st.setString(3, n.text());
                st.setInt(4, n.priority().ordinal());
                st.setLong(5, n.createdAt());
                st.setLong(6, n.readAt());
                st.setInt(7, n.count());
                st.setInt(8, n.delivered() ? 1 : 0);
                st.executeUpdate();
                try (var keys = st.getGeneratedKeys()) {
                    keys.next();
                    id = keys.getLong(1);
                }
            }
            trim(c, n.recipient(), true, pendingCap);
            trim(c, n.recipient(), false, keepDelivered);
            return id;
        });
    }

    private void trim(java.sql.Connection c, UUID who, boolean pending, int keep) throws SQLException {
        List<Long> ids = new java.util.ArrayList<>();
        try (var st = c.prepareStatement("SELECT id FROM " + notes + " WHERE recipient = ? AND delivered = ? ORDER BY priority DESC, id DESC")) {
            st.setString(1, who.toString());
            st.setInt(2, pending ? 0 : 1);
            try (var rs = st.executeQuery()) {
                while (rs.next()) {
                    ids.add(rs.getLong(1));
                }
            }
        }
        for (int i = keep; i < ids.size(); i++) {
            try (var st = c.prepareStatement("DELETE FROM " + notes + " WHERE id = ?")) {
                st.setLong(1, ids.get(i));
                st.executeUpdate();
            }
        }
    }

    public CompletableFuture<List<Notification>> inbox(UUID who, int limit) {
        return db.selectAsync("SELECT id, recipient, category, text, priority, created_at, read_at, cnt, delivered FROM " + notes
                + " WHERE recipient = ? ORDER BY id DESC LIMIT " + Math.max(1, limit), NotificationStore::map, who.toString());
    }

    public CompletableFuture<List<Notification>> pending(UUID who) {
        return db.selectAsync("SELECT id, recipient, category, text, priority, created_at, read_at, cnt, delivered FROM " + notes
                + " WHERE recipient = ? AND delivered = 0 ORDER BY id ASC", NotificationStore::map, who.toString());
    }

    public CompletableFuture<Integer> markDelivered(UUID who) {
        return db.updateAsync("UPDATE " + notes + " SET delivered = 1 WHERE recipient = ? AND delivered = 0", who.toString());
    }

    public CompletableFuture<Integer> markRead(UUID who, long id) {
        return db.updateAsync("UPDATE " + notes + " SET read_at = ? WHERE recipient = ? AND id = ? AND read_at = 0",
                System.currentTimeMillis(), who.toString(), id);
    }

    public CompletableFuture<Integer> markAllRead(UUID who) {
        return db.updateAsync("UPDATE " + notes + " SET read_at = ? WHERE recipient = ? AND read_at = 0",
                System.currentTimeMillis(), who.toString());
    }

    public CompletableFuture<Integer> bumpCount(UUID who, String category, String text, int by) {
        return db.updateAsync("UPDATE " + notes + " SET cnt = cnt + ? WHERE id = (SELECT max(id) FROM (SELECT id FROM " + notes
                + " WHERE recipient = ? AND category = ? AND text = ?) t)", by, who.toString(), category, text);
    }

    public CompletableFuture<Integer> delete(UUID who, long id) {
        return db.updateAsync("DELETE FROM " + notes + " WHERE recipient = ? AND id = ?", who.toString(), id);
    }

    public CompletableFuture<Integer> clear(UUID who) {
        return db.updateAsync("DELETE FROM " + notes + " WHERE recipient = ? AND delivered = 1", who.toString());
    }

    public CompletableFuture<Integer> purgeOlderThan(long cutoff) {
        return db.updateAsync("DELETE FROM " + notes + " WHERE created_at < ? AND delivered = 1", cutoff);
    }

    public CompletableFuture<Map<String, String>> loadPrefs(UUID who) {
        return db.selectAsync("SELECT pref_key, pref_value FROM " + prefs + " WHERE player = ?",
                rs -> Map.entry(rs.getString(1), rs.getString(2)), who.toString()).thenApply(list -> {
            Map<String, String> m = new ConcurrentHashMap<>();
            list.forEach(e -> m.put(e.getKey(), e.getValue()));
            return m;
        });
    }

    public CompletableFuture<Integer> savePref(UUID who, String key, String value) {
        return db.transactionAsync(c -> {
            try (var st = c.prepareStatement("DELETE FROM " + prefs + " WHERE player = ? AND pref_key = ?")) {
                st.setString(1, who.toString());
                st.setString(2, key);
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + prefs + " (player, pref_key, pref_value) VALUES (?,?,?)")) {
                st.setString(1, who.toString());
                st.setString(2, key);
                st.setString(3, value);
                return st.executeUpdate();
            }
        });
    }

    private static Notification map(java.sql.ResultSet rs) throws SQLException {
        return new Notification(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), rs.getString(4),
                Priority.values()[Math.max(0, Math.min(2, rs.getInt(5)))], rs.getLong(6), rs.getLong(7), rs.getInt(8), rs.getInt(9) == 1);
    }
}
