package dev.nexus.graves;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import dev.nexus.core.util.ItemSerializer;
import org.bukkit.inventory.ItemStack;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Table {@code graves}. Writes are synchronous: a grave row is on disk before a death drops anything, and before any item is handed out. */
public final class GraveStore {

    private final DatabaseService db;
    private final String table;

    public GraveStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("graves");
        String text = db.type().name().equals("MYSQL") ? "MEDIUMTEXT" : "TEXT";
        db.migrate("graves", List.of(Migration.of(1, "create graves", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " (ref CHAR(24) NOT NULL PRIMARY KEY, owner CHAR(36) NOT NULL, owner_name VARCHAR(32) NOT NULL, "
                        + "killer CHAR(36), world VARCHAR(64) NOT NULL, x INT NOT NULL, y INT NOT NULL, z INT NOT NULL, xp INT NOT NULL, items " + text + " NOT NULL, "
                        + "created_at BIGINT NOT NULL, owner_until BIGINT NOT NULL, expires_at BIGINT NOT NULL)",
                "CREATE INDEX " + d.table("idx_graves_owner") + " ON " + table + " (owner)"))));
    }

    static String encode(List<ItemStack> items) {
        StringBuilder sb = new StringBuilder();
        for (ItemStack i : items) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(ItemSerializer.toBase64(i));
        }
        return sb.toString();
    }

    static List<ItemStack> decode(String text) {
        List<ItemStack> out = new ArrayList<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        for (String line : text.split("\n")) {
            if (!line.isBlank()) {
                out.add(ItemSerializer.fromBase64(line));
            }
        }
        return out;
    }

    public void insert(Grave g) throws SQLException {
        db.update("INSERT INTO " + table + " (ref, owner, owner_name, killer, world, x, y, z, xp, items, created_at, owner_until, expires_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                g.ref(), g.owner().toString(), g.ownerName(), g.killer() == null ? null : g.killer().toString(), g.worldName(), g.x(), g.y(), g.z(), g.xp(),
                encode(g.items()), g.createdAt(), g.ownerUntil(), g.expiresAt());
    }

    /** Rewrites the contents of a grave; false when the row is gone. */
    public boolean updateContents(String ref, List<ItemStack> items, int xp) throws SQLException {
        return db.update("UPDATE " + table + " SET items = ?, xp = ? WHERE ref = ?", encode(items), xp, ref) == 1;
    }

    /** Deletes the row; true only for the call that removed it. */
    public boolean delete(String ref) throws SQLException {
        return db.update("DELETE FROM " + table + " WHERE ref = ?", ref) == 1;
    }

    public List<Grave> loadAll() throws SQLException {
        return db.select("SELECT ref, owner, owner_name, killer, world, x, y, z, xp, items, created_at, owner_until, expires_at FROM " + table + " ORDER BY created_at", rs -> {
            String killer = rs.getString(4);
            return new Grave(rs.getString(1), UUID.fromString(rs.getString(2)), rs.getString(3), killer == null ? null : UUID.fromString(killer), rs.getString(5),
                    rs.getInt(6), rs.getInt(7), rs.getInt(8), rs.getInt(9), decode(rs.getString(10)), rs.getLong(11), rs.getLong(12), rs.getLong(13));
        });
    }
}
