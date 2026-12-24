package dev.nexus.worlds;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import org.bukkit.Difficulty;
import org.bukkit.World;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

/** Table {@code managed_worlds}: the worlds this plugin created, per server id. */
public final class WorldStore {

    private static final List<String> COLUMNS = List.of("server", "name", "environment", "kind", "seed", "difficulty", "structures", "pvp",
            "autoload", "created_at", "created_by");

    private final DatabaseService db;
    private final String table;

    public WorldStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("managed_worlds");
        db.migrate("worlds", List.of(Migration.of(1, "create managed_worlds", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " (server VARCHAR(32) NOT NULL, name VARCHAR(32) NOT NULL, environment VARCHAR(16) NOT NULL, "
                        + "kind VARCHAR(16) NOT NULL, seed BIGINT NULL, difficulty VARCHAR(16) NOT NULL, structures INT NOT NULL, pvp INT NOT NULL, "
                        + "autoload INT NOT NULL, created_at BIGINT NOT NULL, created_by VARCHAR(40) NOT NULL, PRIMARY KEY (server, name))"))));
    }

    public void save(String server, ManagedWorld w) throws SQLException {
        WorldSpec s = w.spec();
        db.update(db.type().upsert(table, List.of("server", "name"), COLUMNS), server, s.name(), s.environment().name(), s.kind().name(), s.seed(),
                s.difficulty().name(), s.structures() ? 1 : 0, w.pvp() ? 1 : 0, w.autoload() ? 1 : 0, w.createdAt(), w.createdBy());
    }

    public void remove(String server, String name) throws SQLException {
        db.update("DELETE FROM " + table + " WHERE server = ? AND name = ?", server, name);
    }

    public List<ManagedWorld> all(String server) throws SQLException {
        return db.select("SELECT name, environment, kind, seed, difficulty, structures, pvp, autoload, created_at, created_by FROM " + table
                + " WHERE server = ? ORDER BY name", rs -> {
            long seed = rs.getLong(4);
            Long seedValue = rs.wasNull() ? null : seed;
            WorldSpec spec = new WorldSpec(rs.getString(1), World.Environment.valueOf(rs.getString(2)), WorldKind.valueOf(rs.getString(3)), seedValue,
                    Difficulty.valueOf(rs.getString(5)), rs.getInt(6) == 1);
            return new ManagedWorld(spec, rs.getInt(8) == 1, rs.getInt(7) == 1, rs.getLong(9), rs.getString(10));
        }, server);
    }

    public Optional<ManagedWorld> find(String server, String name) throws SQLException {
        return all(server).stream().filter(w -> w.name().equals(name)).findFirst();
    }
}
