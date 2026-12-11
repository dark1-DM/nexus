package dev.nexus.moderation;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code mod_punishments} and {@code mod_reports}. */
public final class ModerationStore {

    private static final String PCOLS = "id, type, target, target_name, staff, staff_name, reason, created_at, expires_at, lifted_at, lifted_by";
    private static final String RCOLS = "id, reporter, reporter_name, target, target_name, reason, created_at, resolved_at, resolved_by";

    private final DatabaseService db;
    private final String punishments;
    private final String reports;

    public ModerationStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.punishments = db.table("mod_punishments");
        this.reports = db.table("mod_reports");
        db.migrate("moderation", List.of(Migration.of(1, "create moderation tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + punishments + " ("
                        + "id " + d.type().autoIncrementPrimaryKey() + ", "
                        + "type VARCHAR(8) NOT NULL, "
                        + "target CHAR(36) NOT NULL, "
                        + "target_name VARCHAR(32) NOT NULL, "
                        + "staff CHAR(36) NOT NULL, "
                        + "staff_name VARCHAR(32) NOT NULL, "
                        + "reason VARCHAR(500) NOT NULL, "
                        + "created_at BIGINT NOT NULL, "
                        + "expires_at BIGINT NOT NULL, "
                        + "lifted_at BIGINT NOT NULL, "
                        + "lifted_by VARCHAR(32) NOT NULL)",
                "CREATE INDEX " + d.table("idx_mod_punish_target") + " ON " + punishments + " (target, id)",
                "CREATE TABLE IF NOT EXISTS " + reports + " ("
                        + "id " + d.type().autoIncrementPrimaryKey() + ", "
                        + "reporter CHAR(36) NOT NULL, "
                        + "reporter_name VARCHAR(32) NOT NULL, "
                        + "target CHAR(36) NOT NULL, "
                        + "target_name VARCHAR(32) NOT NULL, "
                        + "reason VARCHAR(500) NOT NULL, "
                        + "created_at BIGINT NOT NULL, "
                        + "resolved_at BIGINT NOT NULL, "
                        + "resolved_by VARCHAR(32) NOT NULL)"))));
    }

    public CompletableFuture<Long> insert(Punishment p) {
        return db.transactionAsync(c -> {
            try (var st = c.prepareStatement("INSERT INTO " + punishments + " (type, target, target_name, staff, staff_name, reason, created_at, expires_at, lifted_at, lifted_by) VALUES (?,?,?,?,?,?,?,?,?,?)",
                    java.sql.Statement.RETURN_GENERATED_KEYS)) {
                st.setString(1, p.type().name());
                st.setString(2, p.target().toString());
                st.setString(3, p.targetName());
                st.setString(4, p.staff().toString());
                st.setString(5, p.staffName());
                st.setString(6, p.reason());
                st.setLong(7, p.createdAt());
                st.setLong(8, p.expiresAt());
                st.setLong(9, 0);
                st.setString(10, "");
                st.executeUpdate();
                try (var keys = st.getGeneratedKeys()) {
                    keys.next();
                    return keys.getLong(1);
                }
            }
        });
    }

    /** Lifts every active ban or mute of the player. Returns how many rows changed. */
    public CompletableFuture<Integer> lift(UUID target, PunishmentType type, String by, long now) {
        return db.updateAsync("UPDATE " + punishments + " SET lifted_at = ?, lifted_by = ? WHERE target = ? AND type = ? AND lifted_at = 0 AND (expires_at = 0 OR expires_at > ?)",
                now, by, target.toString(), type.name(), now);
    }

    /** Blocking read for the login thread. */
    public Optional<Punishment> activeNow(UUID target, PunishmentType type, long now) throws SQLException {
        return db.selectOne("SELECT " + PCOLS + " FROM " + punishments + " WHERE target = ? AND type = ? AND lifted_at = 0 AND (expires_at = 0 OR expires_at > ?) ORDER BY id DESC",
                ModerationStore::map, target.toString(), type.name(), now);
    }

    public CompletableFuture<Optional<Punishment>> active(UUID target, PunishmentType type, long now) {
        return db.selectOneAsync("SELECT " + PCOLS + " FROM " + punishments + " WHERE target = ? AND type = ? AND lifted_at = 0 AND (expires_at = 0 OR expires_at > ?) ORDER BY id DESC",
                ModerationStore::map, target.toString(), type.name(), now);
    }

    public CompletableFuture<List<Punishment>> history(UUID target, int limit) {
        return db.selectAsync("SELECT " + PCOLS + " FROM " + punishments + " WHERE target = ? ORDER BY id DESC LIMIT " + Math.max(1, limit),
                ModerationStore::map, target.toString());
    }

    public CompletableFuture<List<Punishment>> recent(int limit) {
        return db.selectAsync("SELECT " + PCOLS + " FROM " + punishments + " ORDER BY id DESC LIMIT " + Math.max(1, limit), ModerationStore::map);
    }

    /** Warnings created since {@code since} that were not cleared. */
    public CompletableFuture<Integer> countWarns(UUID target, long since) {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + punishments + " WHERE target = ? AND type = 'WARN' AND lifted_at = 0 AND created_at >= ?",
                rs -> rs.getInt(1), target.toString(), since).thenApply(o -> o.orElse(0));
    }

    public CompletableFuture<Integer> clearWarns(UUID target, String by, long now) {
        return db.updateAsync("UPDATE " + punishments + " SET lifted_at = ?, lifted_by = ? WHERE target = ? AND type = 'WARN' AND lifted_at = 0",
                now, by, target.toString());
    }

    public CompletableFuture<Long> insertReport(Report r) {
        return db.transactionAsync(c -> {
            try (var st = c.prepareStatement("INSERT INTO " + reports + " (reporter, reporter_name, target, target_name, reason, created_at, resolved_at, resolved_by) VALUES (?,?,?,?,?,?,0,'')",
                    java.sql.Statement.RETURN_GENERATED_KEYS)) {
                st.setString(1, r.reporter().toString());
                st.setString(2, r.reporterName());
                st.setString(3, r.target().toString());
                st.setString(4, r.targetName());
                st.setString(5, r.reason());
                st.setLong(6, r.createdAt());
                st.executeUpdate();
                try (var keys = st.getGeneratedKeys()) {
                    keys.next();
                    return keys.getLong(1);
                }
            }
        });
    }

    public CompletableFuture<List<Report>> openReports(int limit) {
        return db.selectAsync("SELECT " + RCOLS + " FROM " + reports + " WHERE resolved_at = 0 ORDER BY id ASC LIMIT " + Math.max(1, limit), ModerationStore::mapReport);
    }

    public CompletableFuture<Integer> openReportsBy(UUID reporter) {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + reports + " WHERE reporter = ? AND resolved_at = 0", rs -> rs.getInt(1), reporter.toString())
                .thenApply(o -> o.orElse(0));
    }

    public CompletableFuture<Integer> resolveReport(long id, String by, long now) {
        return db.updateAsync("UPDATE " + reports + " SET resolved_at = ?, resolved_by = ? WHERE id = ? AND resolved_at = 0", now, by, id);
    }

    private static Punishment map(ResultSet rs) throws SQLException {
        return new Punishment(rs.getLong(1), PunishmentType.valueOf(rs.getString(2)), UUID.fromString(rs.getString(3)), rs.getString(4),
                UUID.fromString(rs.getString(5)), rs.getString(6), rs.getString(7), rs.getLong(8), rs.getLong(9), rs.getLong(10), rs.getString(11));
    }

    private static Report mapReport(ResultSet rs) throws SQLException {
        return new Report(rs.getLong(1), UUID.fromString(rs.getString(2)), rs.getString(3), UUID.fromString(rs.getString(4)),
                rs.getString(5), rs.getString(6), rs.getLong(7), rs.getLong(8), rs.getString(9));
    }
}
