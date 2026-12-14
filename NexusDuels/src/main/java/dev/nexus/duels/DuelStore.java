package dev.nexus.duels;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import dev.nexus.core.util.StoredLocation;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Tables {@code duels_matches} (state ACTIVE, DONE or VOID; every change is a guarded UPDATE from ACTIVE, so a match is settled once),
 * {@code duels_ratings} and {@code duels_return} (where a player stands back up after a match, also after a crash).
 */
public final class DuelStore {

    public record Rating(UUID player, String name, int rating, int wins, int losses, int streak, int bestStreak) {
        public int games() {
            return wins + losses;
        }
    }

    public record Open(String id, UUID first, UUID second, long wagerCents) {
    }

    public record Return(UUID player, StoredLocation where, String gameMode) {
    }

    private final DatabaseService db;
    private final String matches;
    private final String ratings;
    private final String returns;

    public DuelStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.matches = db.table("duels_matches");
        this.ratings = db.table("duels_ratings");
        this.returns = db.table("duels_return");
        db.migrate("duels", List.of(Migration.of(1, "create duel tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + matches + " (id CHAR(24) NOT NULL PRIMARY KEY, first CHAR(36) NOT NULL, second CHAR(36) NOT NULL, arena VARCHAR(48) NOT NULL, "
                        + "wager BIGINT NOT NULL, best_of INT NOT NULL, ranked INT NOT NULL, state VARCHAR(8) NOT NULL, winner CHAR(36), first_delta INT NOT NULL, second_delta INT NOT NULL, "
                        + "score VARCHAR(12), started BIGINT NOT NULL, ended BIGINT)",
                "CREATE INDEX " + d.table("idx_duels_matches_pair") + " ON " + matches + " (first, second, ended)",
                "CREATE TABLE IF NOT EXISTS " + ratings + " (player CHAR(36) NOT NULL PRIMARY KEY, name VARCHAR(32) NOT NULL, rating INT NOT NULL, wins INT NOT NULL, losses INT NOT NULL, "
                        + "streak INT NOT NULL, best_streak INT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + returns + " (player CHAR(36) NOT NULL PRIMARY KEY, world VARCHAR(64) NOT NULL, x DOUBLE NOT NULL, y DOUBLE NOT NULL, z DOUBLE NOT NULL, "
                        + "yaw FLOAT NOT NULL, pitch FLOAT NOT NULL, game_mode VARCHAR(12) NOT NULL)"))));
    }

    // ---- matches ----

    public void insert(Connection c, String id, UUID first, UUID second, String arena, long wager, int bestOf, boolean ranked, long now) throws SQLException {
        try (var st = c.prepareStatement("INSERT INTO " + matches + " (id, first, second, arena, wager, best_of, ranked, state, first_delta, second_delta, started) VALUES (?,?,?,?,?,?,?,'ACTIVE',0,0,?)")) {
            st.setString(1, id);
            st.setString(2, first.toString());
            st.setString(3, second.toString());
            st.setString(4, arena);
            st.setLong(5, wager);
            st.setInt(6, bestOf);
            st.setInt(7, ranked ? 1 : 0);
            st.setLong(8, now);
            st.executeUpdate();
        }
    }

    public void delete(Connection c, String id) throws SQLException {
        try (var st = c.prepareStatement("DELETE FROM " + matches + " WHERE id = ? AND state = 'ACTIVE'")) {
            st.setString(1, id);
            st.executeUpdate();
        }
    }

    /** Moves an ACTIVE match to DONE or VOID. False when it was settled before. */
    public boolean settle(Connection c, String id, String state, UUID winner, int firstDelta, int secondDelta, String score, long now) throws SQLException {
        try (var st = c.prepareStatement("UPDATE " + matches + " SET state = ?, winner = ?, first_delta = ?, second_delta = ?, score = ?, ended = ? WHERE id = ? AND state = 'ACTIVE'")) {
            st.setString(1, state);
            st.setString(2, winner == null ? null : winner.toString());
            st.setInt(3, firstDelta);
            st.setInt(4, secondDelta);
            st.setString(5, score);
            st.setLong(6, now);
            st.setString(7, id);
            return st.executeUpdate() == 1;
        }
    }

    public List<Open> openMatches() throws SQLException {
        return db.select("SELECT id, first, second, wager FROM " + matches + " WHERE state = 'ACTIVE'",
                rs -> new Open(rs.getString(1), UUID.fromString(rs.getString(2)), UUID.fromString(rs.getString(3)), rs.getLong(4)));
    }

    public Optional<String> stateOf(String id) throws SQLException {
        return db.selectOne("SELECT state FROM " + matches + " WHERE id = ?", rs -> rs.getString(1), id);
    }

    /** Ranked, decided matches of this pair (either order) since {@code since}. */
    public int rankedBetween(Connection c, UUID a, UUID b, long since) throws SQLException {
        try (var st = c.prepareStatement("SELECT COUNT(*) FROM " + matches + " WHERE state = 'DONE' AND ranked = 1 AND ended >= ? AND ((first = ? AND second = ?) OR (first = ? AND second = ?))")) {
            st.setLong(1, since);
            st.setString(2, a.toString());
            st.setString(3, b.toString());
            st.setString(4, b.toString());
            st.setString(5, a.toString());
            try (var rs = st.executeQuery()) {
                return rs.next() ? rs.getInt(1) : 0;
            }
        }
    }

    public CompletableFuture<Integer> rankedBetween(UUID a, UUID b, long since) {
        return db.queryAsync(c -> rankedBetween(c, a, b, since));
    }

    public CompletableFuture<List<String>> recent(UUID player, int limit) {
        return db.selectAsync("SELECT first, second, winner, score, wager, ended FROM " + matches + " WHERE state = 'DONE' AND (first = ? OR second = ?) ORDER BY ended DESC LIMIT " + limit, rs -> {
            String winner = rs.getString(3);
            boolean won = player.toString().equals(winner);
            return (won ? "W " : "L ") + rs.getString(4) + " " + rs.getLong(5) / 100.0 + " " + rs.getLong(6);
        }, player.toString(), player.toString());
    }

    // ---- ratings ----

    public Rating rating(Connection c, UUID player, int start) throws SQLException {
        try (var st = c.prepareStatement("SELECT name, rating, wins, losses, streak, best_streak FROM " + ratings + " WHERE player = ?")) {
            st.setString(1, player.toString());
            try (var rs = st.executeQuery()) {
                if (rs.next()) {
                    return new Rating(player, rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6));
                }
            }
        }
        return new Rating(player, "", start, 0, 0, 0, 0);
    }

    public void saveRating(Connection c, Rating r) throws SQLException {
        try (var st = c.prepareStatement("DELETE FROM " + ratings + " WHERE player = ?")) {
            st.setString(1, r.player().toString());
            st.executeUpdate();
        }
        try (var st = c.prepareStatement("INSERT INTO " + ratings + " (player, name, rating, wins, losses, streak, best_streak) VALUES (?,?,?,?,?,?,?)")) {
            st.setString(1, r.player().toString());
            st.setString(2, r.name());
            st.setInt(3, r.rating());
            st.setInt(4, r.wins());
            st.setInt(5, r.losses());
            st.setInt(6, r.streak());
            st.setInt(7, r.bestStreak());
            st.executeUpdate();
        }
    }

    public CompletableFuture<Rating> ratingOf(UUID player, int start) {
        return db.queryAsync(c -> rating(c, player, start));
    }

    public CompletableFuture<List<Rating>> top(int limit, int minGames) {
        return db.selectAsync("SELECT player, name, rating, wins, losses, streak, best_streak FROM " + ratings + " WHERE wins + losses >= ? ORDER BY rating DESC, wins DESC LIMIT " + limit,
                rs -> new Rating(UUID.fromString(rs.getString(1)), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7)), minGames);
    }

    // ---- return points ----

    public void saveReturn(Connection c, Return r) throws SQLException {
        try (var st = c.prepareStatement("DELETE FROM " + returns + " WHERE player = ?")) {
            st.setString(1, r.player().toString());
            st.executeUpdate();
        }
        try (var st = c.prepareStatement("INSERT INTO " + returns + " (player, world, x, y, z, yaw, pitch, game_mode) VALUES (?,?,?,?,?,?,?,?)")) {
            st.setString(1, r.player().toString());
            st.setString(2, r.where().world());
            st.setDouble(3, r.where().x());
            st.setDouble(4, r.where().y());
            st.setDouble(5, r.where().z());
            st.setFloat(6, r.where().yaw());
            st.setFloat(7, r.where().pitch());
            st.setString(8, r.gameMode());
            st.executeUpdate();
        }
    }

    public CompletableFuture<Void> saveReturnAsync(Return r) {
        return db.transactionAsync(c -> {
            saveReturn(c, r);
            return (Void) null;
        });
    }

    public CompletableFuture<Optional<Return>> returnOf(UUID player) {
        return db.selectOneAsync("SELECT world, x, y, z, yaw, pitch, game_mode FROM " + returns + " WHERE player = ?",
                rs -> new Return(player, new StoredLocation(rs.getString(1), rs.getDouble(2), rs.getDouble(3), rs.getDouble(4), rs.getFloat(5), rs.getFloat(6)), rs.getString(7)), player.toString());
    }

    public Optional<Return> returnOfNow(UUID player) throws SQLException {
        return db.selectOne("SELECT world, x, y, z, yaw, pitch, game_mode FROM " + returns + " WHERE player = ?",
                rs -> new Return(player, new StoredLocation(rs.getString(1), rs.getDouble(2), rs.getDouble(3), rs.getDouble(4), rs.getFloat(5), rs.getFloat(6)), rs.getString(7)), player.toString());
    }

    public CompletableFuture<Integer> dropReturn(UUID player) {
        return db.updateAsync("DELETE FROM " + returns + " WHERE player = ?", player.toString());
    }
}
