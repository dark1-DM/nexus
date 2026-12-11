package dev.nexus.achievements;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code ach_progress} (one row per player and achievement) and {@code ach_choice} (chosen title and badge). */
public final class AchievementStore {

    public record Row(String id, long progress, long doneAt) {
    }

    public record Choice(String title, String badge) {
        public static final Choice NONE = new Choice("", "");
    }

    private final DatabaseService db;
    private final String progress;
    private final String choice;

    public AchievementStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.progress = db.table("ach_progress");
        this.choice = db.table("ach_choice");
        db.migrate("achievements", List.of(Migration.of(1, "create achievement tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + progress + " (uuid CHAR(36) NOT NULL, achievement VARCHAR(64) NOT NULL, progress BIGINT NOT NULL, "
                        + "done_at BIGINT NOT NULL DEFAULT 0, PRIMARY KEY (uuid, achievement))",
                "CREATE TABLE IF NOT EXISTS " + choice + " (uuid CHAR(36) NOT NULL PRIMARY KEY, title VARCHAR(64) NOT NULL, badge VARCHAR(64) NOT NULL)"))));
    }

    public CompletableFuture<List<Row>> load(UUID id) {
        return db.selectAsync("SELECT achievement, progress, done_at FROM " + progress + " WHERE uuid = ?",
                rs -> new Row(rs.getString(1), rs.getLong(2), rs.getLong(3)), id.toString());
    }

    public CompletableFuture<Choice> choice(UUID id) {
        return db.selectOneAsync("SELECT title, badge FROM " + choice + " WHERE uuid = ?", rs -> new Choice(rs.getString(1), rs.getString(2)), id.toString())
                .thenApply(o -> o.orElse(Choice.NONE));
    }

    public CompletableFuture<Void> save(UUID id, Map<String, long[]> rows) {
        if (rows.isEmpty()) {
            return CompletableFuture.completedFuture(null);
        }
        return db.transactionAsync(c -> {
            for (var e : rows.entrySet()) {
                try (var st = c.prepareStatement("DELETE FROM " + progress + " WHERE uuid = ? AND achievement = ?")) {
                    st.setString(1, id.toString());
                    st.setString(2, e.getKey());
                    st.executeUpdate();
                }
                try (var st = c.prepareStatement("INSERT INTO " + progress + " (uuid, achievement, progress, done_at) VALUES (?,?,?,?)")) {
                    st.setString(1, id.toString());
                    st.setString(2, e.getKey());
                    st.setLong(3, e.getValue()[0]);
                    st.setLong(4, e.getValue()[1]);
                    st.executeUpdate();
                }
            }
            return (Void) null;
        });
    }

    public CompletableFuture<Integer> delete(UUID id, String achievement) {
        return db.updateAsync("DELETE FROM " + progress + " WHERE uuid = ? AND achievement = ?", id.toString(), achievement);
    }

    public CompletableFuture<Void> saveChoice(UUID id, Choice value) {
        return db.transactionAsync(c -> {
            try (var st = c.prepareStatement("DELETE FROM " + choice + " WHERE uuid = ?")) {
                st.setString(1, id.toString());
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + choice + " (uuid, title, badge) VALUES (?,?,?)")) {
                st.setString(1, id.toString());
                st.setString(2, value.title());
                st.setString(3, value.badge());
                st.executeUpdate();
            }
            return (Void) null;
        });
    }
}
