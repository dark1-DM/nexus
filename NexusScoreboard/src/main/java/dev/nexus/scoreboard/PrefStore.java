package dev.nexus.scoreboard;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Per-player switches. Only players who turned something off have a row, so the table stays small and the
 * whole thing is read once at start-up.
 */
public final class PrefStore {

    private final DatabaseService db;
    private final String table;
    private final Set<UUID> sidebarOff = ConcurrentHashMap.newKeySet();
    private final Set<UUID> tabOff = ConcurrentHashMap.newKeySet();

    public PrefStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.table = db.table("sb_prefs");
        db.migrate("scoreboard", List.of(Migration.of(1, "create preference table", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " (uuid VARCHAR(36) NOT NULL PRIMARY KEY, sidebar_off INT NOT NULL, tab_off INT NOT NULL)"))));
        db.select("SELECT uuid, sidebar_off, tab_off FROM " + table, rs -> {
            UUID id = UUID.fromString(rs.getString(1));
            if (rs.getInt(2) != 0) {
                sidebarOff.add(id);
            }
            if (rs.getInt(3) != 0) {
                tabOff.add(id);
            }
            return id;
        });
    }

    public boolean sidebarOn(UUID id) {
        return !sidebarOff.contains(id);
    }

    public boolean tabOn(UUID id) {
        return !tabOff.contains(id);
    }

    public void setSidebar(UUID id, boolean on) {
        set(sidebarOff, id, on);
        save(id);
    }

    public void setTab(UUID id, boolean on) {
        set(tabOff, id, on);
        save(id);
    }

    private static void set(Set<UUID> off, UUID id, boolean on) {
        if (on) {
            off.remove(id);
        } else {
            off.add(id);
        }
    }

    /** Writes the current state of one player; a player with everything on loses the row. */
    private void save(UUID id) {
        boolean s = sidebarOff.contains(id);
        boolean t = tabOff.contains(id);
        db.transactionAsync(c -> {
            try (var del = c.prepareStatement("DELETE FROM " + table + " WHERE uuid = ?")) {
                del.setString(1, id.toString());
                del.executeUpdate();
            }
            if (s || t) {
                try (var ins = c.prepareStatement("INSERT INTO " + table + " (uuid, sidebar_off, tab_off) VALUES (?, ?, ?)")) {
                    ins.setString(1, id.toString());
                    ins.setInt(2, s ? 1 : 0);
                    ins.setInt(3, t ? 1 : 0);
                    ins.executeUpdate();
                }
            }
            return null;
        });
    }
}
