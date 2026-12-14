package dev.nexus.holograms;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import dev.nexus.core.util.StoredLocation;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code holo_holograms}, {@code holo_lines} and {@code holo_hidden}. */
public final class HologramStore {

    private final DatabaseService db;
    private final String holograms;
    private final String lines;
    private final String hidden;

    public HologramStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.holograms = db.table("holo_holograms");
        this.lines = db.table("holo_lines");
        this.hidden = db.table("holo_hidden");
        db.migrate("holograms", List.of(Migration.of(1, "create hologram tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + holograms + " (name VARCHAR(48) NOT NULL PRIMARY KEY, world VARCHAR(64) NOT NULL, "
                        + "x DOUBLE NOT NULL, y DOUBLE NOT NULL, z DOUBLE NOT NULL, yaw FLOAT NOT NULL, pitch FLOAT NOT NULL, "
                        + "enabled INT NOT NULL, permission VARCHAR(100) NOT NULL, update_ticks INT NOT NULL, personal INT NOT NULL, "
                        + "view_distance DOUBLE NOT NULL, shadow INT NOT NULL, scale FLOAT NOT NULL, background INT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + lines + " (hologram VARCHAR(48) NOT NULL, idx INT NOT NULL, type VARCHAR(8) NOT NULL, "
                        + "content VARCHAR(512) NOT NULL, PRIMARY KEY (hologram, idx))",
                "CREATE TABLE IF NOT EXISTS " + hidden + " (hologram VARCHAR(48) NOT NULL, player CHAR(36) NOT NULL, "
                        + "PRIMARY KEY (hologram, player))"))));
    }

    /** Loads everything; called once at start-up before any other access. */
    public Map<String, Hologram> loadAll() throws SQLException {
        Map<String, Hologram> out = new LinkedHashMap<>();
        for (Hologram h : db.select("SELECT * FROM " + holograms + " ORDER BY name", rs -> {
            Hologram h = new Hologram(rs.getString("name"), new StoredLocation(rs.getString("world"), rs.getDouble("x"),
                    rs.getDouble("y"), rs.getDouble("z"), rs.getFloat("yaw"), rs.getFloat("pitch")));
            h.enabled(rs.getInt("enabled") != 0);
            h.permission(rs.getString("permission"));
            h.updateTicks(rs.getInt("update_ticks"));
            h.personal(rs.getInt("personal") != 0);
            h.viewDistance(rs.getDouble("view_distance"));
            h.shadow(rs.getInt("shadow") != 0);
            h.scale(rs.getFloat("scale"));
            h.background(rs.getInt("background"));
            return h;
        })) {
            out.put(h.name(), h);
        }
        db.select("SELECT hologram, type, content FROM " + lines + " ORDER BY hologram, idx", rs -> {
            Hologram h = out.get(rs.getString(1));
            if (h != null) {
                h.lines().add(new Line(rs.getString(2).equals("ITEM") ? Line.Type.ITEM : Line.Type.TEXT, rs.getString(3)));
            }
            return null;
        });
        db.select("SELECT hologram, player FROM " + hidden, rs -> {
            Hologram h = out.get(rs.getString(1));
            if (h != null) {
                try {
                    h.hiddenFor().add(UUID.fromString(rs.getString(2)));
                } catch (IllegalArgumentException ignored) {
                    // a damaged row is skipped, the rest of the hologram still loads
                }
            }
            return null;
        });
        return out;
    }

    /** Replaces the stored copy of {@code h}. The values are copied first so later edits do not leak into the write. */
    public CompletableFuture<Void> save(Hologram h) {
        final String name = h.name();
        final StoredLocation l = h.location();
        final Object[] main = {name, l.world(), l.x(), l.y(), l.z(), l.yaw(), l.pitch(), h.enabled() ? 1 : 0, h.permission(),
                h.updateTicks(), h.personal() ? 1 : 0, h.viewDistance(), h.shadow() ? 1 : 0, h.scale(), h.background()};
        final List<Line> copy = new ArrayList<>(h.lines());
        final List<UUID> hide = new ArrayList<>(h.hiddenFor());
        return db.transactionAsync(c -> {
            for (String table : List.of(holograms, lines, hidden)) {
                try (var st = c.prepareStatement("DELETE FROM " + table + " WHERE " + (table.equals(holograms) ? "name" : "hologram") + " = ?")) {
                    st.setString(1, name);
                    st.executeUpdate();
                }
            }
            try (var st = c.prepareStatement("INSERT INTO " + holograms + " (name, world, x, y, z, yaw, pitch, enabled, permission, "
                    + "update_ticks, personal, view_distance, shadow, scale, background) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
                for (int i = 0; i < main.length; i++) {
                    st.setObject(i + 1, main[i]);
                }
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + lines + " (hologram, idx, type, content) VALUES (?,?,?,?)")) {
                for (int i = 0; i < copy.size(); i++) {
                    st.setString(1, name);
                    st.setInt(2, i);
                    st.setString(3, copy.get(i).type().name());
                    st.setString(4, copy.get(i).content());
                    st.addBatch();
                }
                st.executeBatch();
            }
            try (var st = c.prepareStatement("INSERT INTO " + hidden + " (hologram, player) VALUES (?,?)")) {
                for (UUID id : hide) {
                    st.setString(1, name);
                    st.setString(2, id.toString());
                    st.addBatch();
                }
                st.executeBatch();
            }
            return null;
        });
    }

    public CompletableFuture<Void> delete(String name) {
        return db.transactionAsync(c -> {
            for (String table : List.of(holograms, lines, hidden)) {
                try (var st = c.prepareStatement("DELETE FROM " + table + " WHERE " + (table.equals(holograms) ? "name" : "hologram") + " = ?")) {
                    st.setString(1, name);
                    st.executeUpdate();
                }
            }
            return null;
        });
    }
}
