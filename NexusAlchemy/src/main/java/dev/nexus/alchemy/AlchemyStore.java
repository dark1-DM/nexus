package dev.nexus.alchemy;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code alchemy_stations}, {@code alchemy_discovered} and {@code alchemy_stats}. */
public final class AlchemyStore {

    private final DatabaseService db;
    private final String stations;
    private final String discovered;
    private final String stats;

    public AlchemyStore(DatabaseService db) throws SQLException {
        this.db = db;
        stations = db.table("alchemy_stations");
        discovered = db.table("alchemy_discovered");
        stats = db.table("alchemy_stats");
        db.migrate("alchemy", List.of(Migration.of(1, "create alchemy tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + stations + " (id " + d.type().autoIncrementPrimaryKey() + ", world VARCHAR(64) NOT NULL, x INT NOT NULL, y INT NOT NULL, z INT NOT NULL, "
                        + "kind VARCHAR(8) NOT NULL, owner CHAR(36) NOT NULL, state VARCHAR(8) NOT NULL, recipe VARCHAR(32) NOT NULL, quality INT NOT NULL, outputs INT NOT NULL, "
                        + "ready_at BIGINT NOT NULL, contents TEXT NOT NULL, payload TEXT NOT NULL)",
                "CREATE UNIQUE INDEX idx_" + stations + "_pos ON " + stations + " (world, x, y, z)",
                "CREATE TABLE IF NOT EXISTS " + discovered + " (player CHAR(36) NOT NULL, recipe VARCHAR(32) NOT NULL, found_at BIGINT NOT NULL, PRIMARY KEY (player, recipe))",
                "CREATE TABLE IF NOT EXISTS " + stats + " (player CHAR(36) NOT NULL PRIMARY KEY, brewed BIGINT NOT NULL DEFAULT 0, drunk BIGINT NOT NULL DEFAULT 0)"))));
    }

    public List<Station> loadStations() throws SQLException {
        return db.select("SELECT id, world, x, y, z, kind, owner, state, recipe, quality, outputs, ready_at, contents, payload FROM " + stations, rs -> {
            Station s = new Station(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), Station.Kind.valueOf(rs.getString(6)), UUID.fromString(rs.getString(7)),
                    Station.State.valueOf(rs.getString(8)));
            s.recipe = rs.getString(9);
            s.quality = rs.getInt(10);
            s.outputs = rs.getInt(11);
            s.readyAt = rs.getLong(12);
            String c = rs.getString(13);
            if (!c.isEmpty()) {
                s.contents.addAll(List.of(c.split(";")));
            }
            s.payload = rs.getString(14);
            return s;
        });
    }

    public long insert(String world, int x, int y, int z, Station.Kind kind, UUID owner) throws SQLException {
        return db.query(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + stations + " (world, x, y, z, kind, owner, state, recipe, quality, outputs, ready_at, contents, payload) VALUES (?,?,?,?,?,?,?,'',0,0,0,'','')",
                    Statement.RETURN_GENERATED_KEYS)) {
                DatabaseService.bind(ps, world, x, y, z, kind.name(), owner.toString(), kind == Station.Kind.CAULDRON ? Station.State.IDLE.name() : Station.State.IDLE.name());
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    return keys.next() ? keys.getLong(1) : 0L;
                }
            }
        });
    }

    public boolean delete(long id) throws SQLException {
        return db.update("DELETE FROM " + stations + " WHERE id = ?", id) > 0;
    }

    /** Blocking write of the whole state. Anything that gives or takes items waits for this to return. */
    public void save(Station s) throws SQLException {
        db.update("UPDATE " + stations + " SET state = ?, recipe = ?, quality = ?, outputs = ?, ready_at = ?, contents = ?, payload = ? WHERE id = ?",
                s.state.name(), s.recipe, s.quality, s.outputs, s.readyAt, String.join(";", s.contents), s.payload, s.id);
    }

    /** Takes one finished flask out of a cauldron: true only when a row still had outputs left. */
    public boolean takeOutput(long id) throws SQLException {
        return db.update("UPDATE " + stations + " SET outputs = outputs - 1 WHERE id = ? AND outputs > 0 AND state = 'READY'", id) > 0;
    }

    public Set<String> discovered(UUID player) throws SQLException {
        return new HashSet<>(db.select("SELECT recipe FROM " + discovered + " WHERE player = ?", rs -> rs.getString(1), player.toString()));
    }

    /** True when this call recorded the discovery. */
    public boolean discover(UUID player, String recipe) throws SQLException {
        return db.transaction(c -> {
            try (PreparedStatement sel = c.prepareStatement("SELECT 1 FROM " + discovered + " WHERE player = ? AND recipe = ?")) {
                DatabaseService.bind(sel, player.toString(), recipe);
                try (ResultSet rs = sel.executeQuery()) {
                    if (rs.next()) {
                        return false;
                    }
                }
            }
            try (PreparedStatement ins = c.prepareStatement("INSERT INTO " + discovered + " (player, recipe, found_at) VALUES (?,?,?)")) {
                DatabaseService.bind(ins, player.toString(), recipe, System.currentTimeMillis());
                ins.executeUpdate();
            }
            return true;
        });
    }

    public CompletableFuture<Void> count(UUID player, boolean brewed) {
        return db.runAsync(c -> {
            String col = brewed ? "brewed" : "drunk";
            try (PreparedStatement up = c.prepareStatement("UPDATE " + stats + " SET " + col + " = " + col + " + 1 WHERE player = ?")) {
                up.setString(1, player.toString());
                if (up.executeUpdate() == 0) {
                    try (PreparedStatement ins = c.prepareStatement("INSERT INTO " + stats + " (player, brewed, drunk) VALUES (?,?,?)")) {
                        DatabaseService.bind(ins, player.toString(), brewed ? 1 : 0, brewed ? 0 : 1);
                        ins.executeUpdate();
                    }
                }
            }
        });
    }

    public long[] totals(UUID player) throws SQLException {
        return db.selectOne("SELECT brewed, drunk FROM " + stats + " WHERE player = ?", rs -> new long[]{rs.getLong(1), rs.getLong(2)}, player.toString()).orElse(new long[]{0, 0});
    }
}
