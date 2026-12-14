package dev.nexus.classes;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Tables {@code class_players} (current class), {@code class_progress} (level, XP, spec and loadout per player and class).
 * Writes for one player run in order through {@code forPlayer}.
 */
public final class ClassStore {

    public record Usage(String classId, int players, double avgLevel, long casts) {
    }

    private final DatabaseService db;
    private final String players;
    private final String progress;

    public ClassStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.players = db.table("class_players");
        this.progress = db.table("class_progress");
        db.migrate("classes", List.of(Migration.of(1, "create class tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + players + " (uuid CHAR(36) NOT NULL PRIMARY KEY, class_id VARCHAR(24), chosen_at BIGINT NOT NULL DEFAULT 0, selected INT NOT NULL DEFAULT 0)",
                "CREATE TABLE IF NOT EXISTS " + progress + " (uuid CHAR(36) NOT NULL, class_id VARCHAR(24) NOT NULL, level INT NOT NULL, xp DOUBLE NOT NULL, total_xp DOUBLE NOT NULL, "
                        + "casts BIGINT NOT NULL DEFAULT 0, spec VARCHAR(24) NOT NULL DEFAULT '', loadout VARCHAR(200) NOT NULL DEFAULT '', PRIMARY KEY (uuid, class_id))"))));
    }

    public CompletableFuture<PlayerClass> load(UUID uuid) {
        return db.forPlayer(uuid).queryAsync(conn -> {
            PlayerClass data = new PlayerClass();
            try (var ps = conn.prepareStatement("SELECT class_id, chosen_at, selected FROM " + players + " WHERE uuid = ?")) {
                DatabaseService.bind(ps, uuid.toString());
                try (var rs = ps.executeQuery()) {
                    if (rs.next()) {
                        data.current = rs.getString(1);
                        data.chosenAt = rs.getLong(2);
                        data.selectedSlot = rs.getInt(3);
                    }
                }
            }
            try (var ps = conn.prepareStatement("SELECT class_id, level, xp, total_xp, casts, spec, loadout FROM " + progress + " WHERE uuid = ?")) {
                DatabaseService.bind(ps, uuid.toString());
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        PlayerClass.Progress p = new PlayerClass.Progress();
                        p.level = rs.getInt(2);
                        p.xp = rs.getDouble(3);
                        p.total = rs.getDouble(4);
                        p.casts = rs.getLong(5);
                        p.spec = rs.getString(6);
                        String[] parts = rs.getString(7).split(",", -1);
                        for (int i = 0; i < parts.length && i < p.loadout.length; i++) {
                            p.loadout[i] = parts[i].isEmpty() ? null : parts[i];
                        }
                        data.progress.put(rs.getString(1), p);
                    }
                }
            }
            return data;
        });
    }

    public CompletableFuture<Void> savePlayer(UUID uuid, PlayerClass data) {
        String current = data.current;
        long chosen = data.chosenAt;
        int selected = data.selectedSlot;
        return db.forPlayer(uuid).runAsync(conn -> {
            try (var ps = conn.prepareStatement(db.type().upsert(players, List.of("uuid"), List.of("uuid", "class_id", "chosen_at", "selected")))) {
                DatabaseService.bind(ps, uuid.toString(), current, chosen, selected);
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> saveProgress(UUID uuid, String classId, PlayerClass.Progress p) {
        int level = p.level;
        double xp = p.xp;
        double total = p.total;
        long casts = p.casts;
        String spec = p.spec;
        StringBuilder lo = new StringBuilder();
        for (int i = 0; i < p.loadout.length; i++) {
            lo.append(i == 0 ? "" : ",").append(p.loadout[i] == null ? "" : p.loadout[i]);
        }
        String loadout = lo.toString();
        return db.forPlayer(uuid).runAsync(conn -> {
            try (var ps = conn.prepareStatement(db.type().upsert(progress, List.of("uuid", "class_id"),
                    List.of("uuid", "class_id", "level", "xp", "total_xp", "casts", "spec", "loadout")))) {
                DatabaseService.bind(ps, uuid.toString(), classId, level, xp, total, casts, spec, loadout);
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> reset(UUID uuid) {
        return db.forPlayer(uuid).runAsync(conn -> {
            try (var ps = conn.prepareStatement("DELETE FROM " + players + " WHERE uuid = ?")) {
                DatabaseService.bind(ps, uuid.toString());
                ps.executeUpdate();
            }
            try (var ps = conn.prepareStatement("DELETE FROM " + progress + " WHERE uuid = ?")) {
                DatabaseService.bind(ps, uuid.toString());
                ps.executeUpdate();
            }
        });
    }

    /** Players per class, their average level and total casts, for the balance panel. */
    public CompletableFuture<List<Usage>> usage() {
        return db.selectAsync("SELECT p.class_id, COUNT(*), AVG(g.level), COALESCE(SUM(g.casts),0) FROM " + players + " p JOIN " + progress
                + " g ON g.uuid = p.uuid AND g.class_id = p.class_id WHERE p.class_id IS NOT NULL GROUP BY p.class_id ORDER BY COUNT(*) DESC",
                rs -> new Usage(rs.getString(1), rs.getInt(2), rs.getDouble(3), rs.getLong(4)));
    }
}
