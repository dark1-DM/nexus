package dev.nexus.fishing;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code fish_records}, {@code fish_collection}, {@code fishing_tournaments}, {@code fishing_scores} and {@code fishing_prizes}. */
public final class FishStore {

    public record Entry(String fish, long count, double size, double weight, long firstAt) {
    }

    public record CatchResult(boolean newSpecies, boolean newRecord, int species) {
    }

    public record TournamentRow(long id, String scoring, long startedAt, long endsAt, String status) {
    }

    public record ScoreRow(UUID player, double score, int catches) {
    }

    private final DatabaseService db;
    private final String records;
    private final String collection;
    private final String tournaments;
    private final String scores;
    private final String prizes;

    public FishStore(DatabaseService db) throws SQLException {
        this.db = db;
        records = db.table("fish_records");
        collection = db.table("fish_collection");
        tournaments = db.table("fishing_tournaments");
        scores = db.table("fishing_scores");
        prizes = db.table("fishing_prizes");
        db.migrate("fishing", List.of(Migration.of(1, "create fishing tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + records + " (player CHAR(36) NOT NULL, fish VARCHAR(32) NOT NULL, size DOUBLE NOT NULL, weight DOUBLE NOT NULL, caught_at BIGINT NOT NULL, PRIMARY KEY (player, fish))",
                "CREATE TABLE IF NOT EXISTS " + collection + " (player CHAR(36) NOT NULL, fish VARCHAR(32) NOT NULL, caught BIGINT NOT NULL DEFAULT 0, first_at BIGINT NOT NULL, PRIMARY KEY (player, fish))",
                "CREATE TABLE IF NOT EXISTS " + tournaments + " (id " + d.type().autoIncrementPrimaryKey() + ", scoring VARCHAR(16) NOT NULL, started_at BIGINT NOT NULL, ends_at BIGINT NOT NULL, status VARCHAR(8) NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + scores + " (tournament BIGINT NOT NULL, player CHAR(36) NOT NULL, score DOUBLE NOT NULL, catches INT NOT NULL, PRIMARY KEY (tournament, player))",
                "CREATE TABLE IF NOT EXISTS " + prizes + " (tournament BIGINT NOT NULL, player CHAR(36) NOT NULL, rank_no INT NOT NULL, claimed INT NOT NULL DEFAULT 0, PRIMARY KEY (tournament, player))"))));
    }

    /** Writes one catch: collection count, personal best (by weight) and whether the species is new. */
    public CompletableFuture<CatchResult> recordCatch(UUID player, String fish, double size, double weight, long now) {
        return db.queryAsync(c -> {
            boolean newSpecies = false;
            boolean newRecord = false;
            try (PreparedStatement up = c.prepareStatement("UPDATE " + collection + " SET caught = caught + 1 WHERE player = ? AND fish = ?")) {
                DatabaseService.bind(up, player.toString(), fish);
                if (up.executeUpdate() == 0) {
                    newSpecies = true;
                    try (PreparedStatement ins = c.prepareStatement("INSERT INTO " + collection + " (player, fish, caught, first_at) VALUES (?,?,1,?)")) {
                        DatabaseService.bind(ins, player.toString(), fish, now);
                        ins.executeUpdate();
                    }
                }
            }
            try (PreparedStatement sel = c.prepareStatement("SELECT weight FROM " + records + " WHERE player = ? AND fish = ?")) {
                DatabaseService.bind(sel, player.toString(), fish);
                try (ResultSet rs = sel.executeQuery()) {
                    if (!rs.next()) {
                        newRecord = true;
                        try (PreparedStatement ins = c.prepareStatement("INSERT INTO " + records + " (player, fish, size, weight, caught_at) VALUES (?,?,?,?,?)")) {
                            DatabaseService.bind(ins, player.toString(), fish, size, weight, now);
                            ins.executeUpdate();
                        }
                    } else if (weight > rs.getDouble(1)) {
                        newRecord = true;
                        try (PreparedStatement upd = c.prepareStatement("UPDATE " + records + " SET size = ?, weight = ?, caught_at = ? WHERE player = ? AND fish = ?")) {
                            DatabaseService.bind(upd, size, weight, now, player.toString(), fish);
                            upd.executeUpdate();
                        }
                    }
                }
            }
            int species = 0;
            try (PreparedStatement cnt = c.prepareStatement("SELECT COUNT(*) FROM " + collection + " WHERE player = ?")) {
                cnt.setString(1, player.toString());
                try (ResultSet rs = cnt.executeQuery()) {
                    species = rs.next() ? rs.getInt(1) : 0;
                }
            }
            return new CatchResult(newSpecies, newRecord, species);
        });
    }

    public CompletableFuture<Map<String, Entry>> log(UUID player) {
        return db.queryAsync(c -> {
            Map<String, Entry> out = new LinkedHashMap<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT c.fish, c.caught, COALESCE(r.size, 0), COALESCE(r.weight, 0), c.first_at FROM " + collection + " c LEFT JOIN " + records
                    + " r ON r.player = c.player AND r.fish = c.fish WHERE c.player = ? ORDER BY c.first_at")) {
                ps.setString(1, player.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.put(rs.getString(1), new Entry(rs.getString(1), rs.getLong(2), rs.getDouble(3), rs.getDouble(4), rs.getLong(5)));
                    }
                }
            }
            return out;
        });
    }

    // ---- tournaments

    public long startTournament(String scoring, long now, long endsAt) throws SQLException {
        return db.query(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + tournaments + " (scoring, started_at, ends_at, status) VALUES (?,?,?, 'ACTIVE')", Statement.RETURN_GENERATED_KEYS)) {
                DatabaseService.bind(ps, scoring, now, endsAt);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    return keys.next() ? keys.getLong(1) : 0L;
                }
            }
        });
    }

    public TournamentRow activeTournament() throws SQLException {
        return db.selectOne("SELECT id, scoring, started_at, ends_at, status FROM " + tournaments + " WHERE status = 'ACTIVE' ORDER BY id DESC",
                rs -> new TournamentRow(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getLong(4), rs.getString(5))).orElse(null);
    }

    public List<ScoreRow> scores(long tournament) throws SQLException {
        return db.select("SELECT player, score, catches FROM " + scores + " WHERE tournament = ? ORDER BY score DESC",
                rs -> new ScoreRow(UUID.fromString(rs.getString(1)), rs.getDouble(2), rs.getInt(3)), tournament);
    }

    public CompletableFuture<Void> saveScore(long tournament, UUID player, double score, int catches) {
        return db.runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + scores + " SET score = ?, catches = ? WHERE tournament = ? AND player = ?")) {
                DatabaseService.bind(ps, score, catches, tournament, player.toString());
                if (ps.executeUpdate() == 0) {
                    try (PreparedStatement ins = c.prepareStatement("INSERT INTO " + scores + " (tournament, player, score, catches) VALUES (?,?,?,?)")) {
                        DatabaseService.bind(ins, tournament, player.toString(), score, catches);
                        ins.executeUpdate();
                    }
                }
            }
        });
    }

    /** Closes the tournament and writes the prize rows in one transaction. False when somebody else closed it first. */
    public CompletableFuture<Boolean> finish(long tournament, List<UUID> ranked) {
        return db.transactionAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + tournaments + " SET status = 'ENDED' WHERE id = ? AND status = 'ACTIVE'")) {
                ps.setLong(1, tournament);
                if (ps.executeUpdate() == 0) {
                    return false;
                }
            }
            try (PreparedStatement ins = c.prepareStatement("INSERT INTO " + prizes + " (tournament, player, rank_no, claimed) VALUES (?,?,?,0)")) {
                int rank = 1;
                for (UUID u : ranked) {
                    DatabaseService.bind(ins, tournament, u.toString(), rank++);
                    ins.addBatch();
                }
                ins.executeBatch();
            }
            return true;
        });
    }

    public record Prize(long tournament, int rank) {
    }

    /** Marks claimed prizes as unclaimed again, for a player who left before they could be handed out. */
    public CompletableFuture<Void> releasePrizes(UUID player, List<Prize> won) {
        return db.runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + prizes + " SET claimed = 0 WHERE tournament = ? AND player = ?")) {
                for (Prize p : won) {
                    DatabaseService.bind(ps, p.tournament(), player.toString());
                    ps.executeUpdate();
                }
            }
        });
    }

    /** Takes every unclaimed prize of the player; each row is flipped to claimed before it is returned, so a prize is handed out once. */
    public List<Prize> claimPrizes(UUID player) throws SQLException {
        return db.transaction(c -> {
            List<Prize> out = new ArrayList<>();
            try (PreparedStatement sel = c.prepareStatement("SELECT tournament, rank_no FROM " + prizes + " WHERE player = ? AND claimed = 0")) {
                sel.setString(1, player.toString());
                try (ResultSet rs = sel.executeQuery()) {
                    while (rs.next()) {
                        out.add(new Prize(rs.getLong(1), rs.getInt(2)));
                    }
                }
            }
            List<Prize> won = new ArrayList<>();
            try (PreparedStatement upd = c.prepareStatement("UPDATE " + prizes + " SET claimed = 1 WHERE tournament = ? AND player = ? AND claimed = 0")) {
                for (Prize p : out) {
                    DatabaseService.bind(upd, p.tournament(), player.toString());
                    if (upd.executeUpdate() == 1) {
                        won.add(p);
                    }
                }
            }
            return won;
        });
    }
}
