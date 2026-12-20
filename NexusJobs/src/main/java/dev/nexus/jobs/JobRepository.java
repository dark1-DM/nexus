package dev.nexus.jobs;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Tables (all with NexusCore's prefix):
 * <ul>
 *   <li>{@code job_progress}: one row per player and job (level, XP, total XP, money earned, actions, member or not)</li>
 *   <li>{@code job_daily}: money and XP earned per player and day (daily limits)</li>
 *   <li>{@code job_explore}: which players were paid for discovering which chunk</li>
 * </ul>
 * Leaderboards join NexusCore's {@code players} table for names. Everything runs off the main thread.
 */
public final class JobRepository {

    public record TopEntry(UUID uuid, String name, int level, double value) {
    }

    public record JobTotals(String job, int members, int players, double earned, int highest, double averageLevel) {
    }

    /** One saved job row. */
    public record Row(String job, int level, double xp, double total, double earned, long actions, boolean active, long joinedAt) {
    }

    /** A row from another plugin to import. */
    public record ImportRow(UUID uuid, String name, String job, int level, double xp) {
    }

    private final DatabaseService db;
    private final String table;
    private final String daily;
    private final String explore;
    private final String players;

    public JobRepository(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("job_progress");
        this.daily = db.table("job_daily");
        this.explore = db.table("job_explore");
        this.players = db.table("players");
        db.migrate("jobs", List.of(Migration.of(1, "create job tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " ("
                        + "uuid CHAR(36) NOT NULL, "
                        + "job VARCHAR(32) NOT NULL, "
                        + "level INT NOT NULL, "
                        + "xp DOUBLE NOT NULL, "
                        + "total_xp DOUBLE NOT NULL, "
                        + "earned DOUBLE NOT NULL DEFAULT 0, "
                        + "actions BIGINT NOT NULL DEFAULT 0, "
                        + "active INT NOT NULL DEFAULT 0, "
                        + "joined_at BIGINT NOT NULL DEFAULT 0, "
                        + "PRIMARY KEY (uuid, job))",
                "CREATE INDEX " + d.table("job_progress_rank_idx") + " ON " + table + " (job, level, total_xp)",
                "CREATE TABLE IF NOT EXISTS " + daily + " ("
                        + "uuid CHAR(36) NOT NULL, "
                        + "day BIGINT NOT NULL, "
                        + "money DOUBLE NOT NULL, "
                        + "xp DOUBLE NOT NULL, "
                        + "PRIMARY KEY (uuid, day))",
                "CREATE TABLE IF NOT EXISTS " + explore + " ("
                        + "world VARCHAR(64) NOT NULL, "
                        + "cx INT NOT NULL, "
                        + "cz INT NOT NULL, "
                        + "uuid CHAR(36) NOT NULL, "
                        + "PRIMARY KEY (world, cx, cz, uuid))")),
                Migration.of(2, "create job salary store", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + db.table("job_salary") + " ("
                        + "uuid CHAR(36) NOT NULL, "
                        + "amount DOUBLE NOT NULL, "
                        + "intervals INT NOT NULL, "
                        + "PRIMARY KEY (uuid))"))));
    }

    /** A player's jobs and today's counters. */
    public CompletableFuture<PlayerJobs> load(UUID uuid, long day) {
        return db.forPlayer(uuid).queryAsync(conn -> {
            PlayerJobs data = new PlayerJobs();
            data.day = day;
            try (var ps = conn.prepareStatement("SELECT job, level, xp, total_xp, earned, actions, active, joined_at FROM " + table
                    + " WHERE uuid = ? ORDER BY joined_at")) {
                DatabaseService.bind(ps, uuid.toString());
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        data.jobs.put(rs.getString(1), new PlayerJobs.Entry(rs.getInt(2), rs.getDouble(3), rs.getDouble(4),
                                rs.getDouble(5), rs.getLong(6), rs.getInt(7) != 0, rs.getLong(8)));
                    }
                }
            }
            try (var ps = conn.prepareStatement("SELECT money, xp FROM " + daily + " WHERE uuid = ? AND day = ?")) {
                DatabaseService.bind(ps, uuid.toString(), day);
                try (var rs = ps.executeQuery()) {
                    if (rs.next()) {
                        data.moneyToday = rs.getDouble(1);
                        data.xpToday = rs.getDouble(2);
                    }
                }
            }
            try (var ps = conn.prepareStatement("SELECT amount, intervals FROM " + db.table("job_salary") + " WHERE uuid = ?")) {
                DatabaseService.bind(ps, uuid.toString());
                try (var rs = ps.executeQuery()) {
                    if (rs.next()) {
                        data.salaryStored = rs.getDouble(1);
                        data.salaryIntervals = rs.getInt(2);
                    }
                }
            }
            return data;
        });
    }

    /** Writes the salary waiting to be claimed. */
    public CompletableFuture<Void> saveSalary(UUID uuid, double amount, int intervals) {
        String up = db.type().upsert(db.table("job_salary"), List.of("uuid"), List.of("uuid", "amount", "intervals"));
        return db.forPlayer(uuid).transactionAsync(conn -> {
            try (var ps = conn.prepareStatement(up)) {
                DatabaseService.bind(ps, uuid.toString(), amount, intervals);
                ps.executeUpdate();
            }
            return null;
        });
    }

    /** Writes job rows and (when given) today's counters in one transaction. Old daily rows are cleaned up. */
    public CompletableFuture<Void> save(UUID uuid, List<Row> rows, long day, double money, double xp, boolean writeDaily) {
        String up = db.type().upsert(table, List.of("uuid", "job"),
                List.of("uuid", "job", "level", "xp", "total_xp", "earned", "actions", "active", "joined_at"));
        String upDaily = db.type().upsert(daily, List.of("uuid", "day"), List.of("uuid", "day", "money", "xp"));
        return db.forPlayer(uuid).transactionAsync(conn -> {
            if (!rows.isEmpty()) {
                try (var ps = conn.prepareStatement(up)) {
                    for (Row r : rows) {
                        DatabaseService.bind(ps, uuid.toString(), r.job(), r.level(), r.xp(), r.total(), r.earned(), r.actions(),
                                r.active() ? 1 : 0, r.joinedAt());
                        ps.addBatch();
                    }
                    ps.executeBatch();
                }
            }
            if (writeDaily) {
                try (var ps = conn.prepareStatement(upDaily)) {
                    DatabaseService.bind(ps, uuid.toString(), day, money, xp);
                    ps.executeUpdate();
                }
                try (var ps = conn.prepareStatement("DELETE FROM " + daily + " WHERE uuid = ? AND day < ?")) {
                    DatabaseService.bind(ps, uuid.toString(), day - 1);
                    ps.executeUpdate();
                }
            }
            return null;
        });
    }

    /** Deletes a player's progress (one job or all) and, for all jobs, their daily counters. */
    public CompletableFuture<Void> delete(UUID uuid, String job) {
        return db.forPlayer(uuid).transactionAsync(conn -> {
            try (var ps = conn.prepareStatement(job == null ? "DELETE FROM " + table + " WHERE uuid = ?"
                    : "DELETE FROM " + table + " WHERE uuid = ? AND job = ?")) {
                if (job == null) {
                    DatabaseService.bind(ps, uuid.toString());
                } else {
                    DatabaseService.bind(ps, uuid.toString(), job);
                }
                ps.executeUpdate();
            }
            if (job == null) {
                try (var ps = conn.prepareStatement("DELETE FROM " + daily + " WHERE uuid = ?")) {
                    DatabaseService.bind(ps, uuid.toString());
                    ps.executeUpdate();
                }
            }
            return null;
        });
    }

    /** Best players in one job (members and former members) by level, then total XP. */
    public CompletableFuture<List<TopEntry>> top(String job, int limit) {
        return db.selectAsync("SELECT j.uuid, p.name, j.level, j.total_xp FROM " + table + " j LEFT JOIN " + players
                        + " p ON p.uuid = j.uuid WHERE j.job = ? ORDER BY j.level DESC, j.total_xp DESC LIMIT " + Math.max(1, limit),
                rs -> new TopEntry(UUID.fromString(rs.getString(1)), name(rs.getString(2)), rs.getInt(3), rs.getDouble(4)), job);
    }

    /** Players who earned the most money from jobs in total. {@code level} is the sum of their job levels. */
    public CompletableFuture<List<TopEntry>> topEarned(int limit) {
        return db.selectAsync("SELECT j.uuid, MAX(p.name), SUM(j.level), SUM(j.earned) AS money FROM " + table + " j LEFT JOIN "
                        + players + " p ON p.uuid = j.uuid GROUP BY j.uuid ORDER BY money DESC LIMIT " + Math.max(1, limit),
                rs -> new TopEntry(UUID.fromString(rs.getString(1)), name(rs.getString(2)), rs.getInt(3), rs.getDouble(4)));
    }

    /** All rows of one player (for statistics of offline players). */
    public CompletableFuture<List<Row>> rows(UUID uuid) {
        return db.forPlayer(uuid).selectAsync("SELECT job, level, xp, total_xp, earned, actions, active, joined_at FROM " + table
                        + " WHERE uuid = ? ORDER BY joined_at",
                rs -> new Row(rs.getString(1), rs.getInt(2), rs.getDouble(3), rs.getDouble(4), rs.getDouble(5), rs.getLong(6),
                        rs.getInt(7) != 0, rs.getLong(8)), uuid);
    }

    public CompletableFuture<List<JobTotals>> totals() {
        return db.selectAsync("SELECT job, SUM(active), COUNT(*), SUM(earned), MAX(level), AVG(level) FROM " + table + " GROUP BY job",
                rs -> new JobTotals(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getDouble(4), rs.getInt(5), rs.getDouble(6)));
    }

    /**
     * Records that a player discovered a chunk when fewer than {@code maxPlayers} were there before and this player
     * was not. Returns the player's position (1 = first), or 0 when they don't get paid.
     */
    public CompletableFuture<Integer> explore(String world, int cx, int cz, UUID uuid, int maxPlayers) {
        return db.transactionAsync(conn -> {
            int count = 0;
            boolean seen = false;
            try (var ps = conn.prepareStatement("SELECT uuid FROM " + explore + " WHERE world = ? AND cx = ? AND cz = ?")) {
                DatabaseService.bind(ps, world, cx, cz);
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        count++;
                        seen |= rs.getString(1).equals(uuid.toString());
                    }
                }
            }
            if (seen || count >= maxPlayers) {
                return 0;
            }
            try (var ps = conn.prepareStatement("INSERT INTO " + explore + " (world, cx, cz, uuid) VALUES (?, ?, ?, ?)")) {
                DatabaseService.bind(ps, world, cx, cz, uuid.toString());
                ps.executeUpdate();
            }
            return count + 1;
        });
    }

    /**
     * Imports rows from another plugin. Existing NexusJobs progress is never overwritten: a row is only written when
     * the player has no row for that job yet. Imported jobs count as joined. Returns how many rows were written.
     */
    public CompletableFuture<Integer> importRows(List<ImportRow> rows, long now) {
        String insert = "INSERT INTO " + table + " (uuid, job, level, xp, total_xp, earned, actions, active, joined_at)"
                + " VALUES (?, ?, ?, ?, ?, 0, 0, 1, ?)";
        return db.transactionAsync(conn -> {
            int written = 0;
            try (var check = conn.prepareStatement("SELECT 1 FROM " + table + " WHERE uuid = ? AND job = ?");
                 var ps = conn.prepareStatement(insert)) {
                for (ImportRow r : rows) {
                    DatabaseService.bind(check, r.uuid().toString(), r.job());
                    try (var rs = check.executeQuery()) {
                        if (rs.next()) {
                            continue;
                        }
                    }
                    DatabaseService.bind(ps, r.uuid().toString(), r.job(), r.level(), r.xp(), r.xp(), now);
                    ps.executeUpdate();
                    written++;
                }
            }
            return written;
        });
    }

    private static String name(String n) {
        return n == null ? "?" : n;
    }

}
