package dev.nexus.portals;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import dev.nexus.core.util.StoredLocation;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Tables {@code portal_portals} and {@code portal_commands}. */
public final class PortalStore {

    private final DatabaseService db;
    private final String portals;
    private final String commands;

    public PortalStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.portals = db.table("portal_portals");
        this.commands = db.table("portal_commands");
        db.migrate("portals", List.of(Migration.of(1, "create portal tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + portals + " (name VARCHAR(48) NOT NULL PRIMARY KEY, world VARCHAR(64) NOT NULL, "
                        + "min_x INT NOT NULL, min_y INT NOT NULL, min_z INT NOT NULL, max_x INT NOT NULL, max_y INT NOT NULL, max_z INT NOT NULL, "
                        + "dest_type VARCHAR(12) NOT NULL, dest_target VARCHAR(64) NOT NULL, dest_world VARCHAR(64) NOT NULL, "
                        + "dest_x DOUBLE NOT NULL, dest_y DOUBLE NOT NULL, dest_z DOUBLE NOT NULL, dest_yaw FLOAT NOT NULL, dest_pitch FLOAT NOT NULL, "
                        + "permission VARCHAR(100) NOT NULL, cooldown INT NOT NULL, warmup INT NOT NULL, safe INT NOT NULL, enabled INT NOT NULL, "
                        + "particle VARCHAR(40) NOT NULL, sound VARCHAR(80) NOT NULL, message VARCHAR(300) NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + commands + " (portal VARCHAR(48) NOT NULL, idx INT NOT NULL, line VARCHAR(256) NOT NULL, "
                        + "PRIMARY KEY (portal, idx))"))));
    }

    public Map<String, Portal> loadAll() throws SQLException {
        Map<String, Portal> out = new LinkedHashMap<>();
        for (Portal p : db.select("SELECT * FROM " + portals + " ORDER BY name", rs -> {
            Portal portal = new Portal(rs.getString("name"), rs.getString("world"), rs.getInt("min_x"), rs.getInt("min_y"), rs.getInt("min_z"),
                    rs.getInt("max_x"), rs.getInt("max_y"), rs.getInt("max_z"));
            Destination.Type type;
            try {
                type = Destination.Type.valueOf(rs.getString("dest_type"));
            } catch (IllegalArgumentException e) {
                type = Destination.Type.NONE;
            }
            portal.destination(switch (type) {
                case NONE -> Destination.NONE;
                case LOCATION -> Destination.at(new StoredLocation(rs.getString("dest_world"), rs.getDouble("dest_x"), rs.getDouble("dest_y"),
                        rs.getDouble("dest_z"), rs.getFloat("dest_yaw"), rs.getFloat("dest_pitch")));
                case WORLD -> Destination.world(rs.getString("dest_target"));
                case SPAWN -> Destination.spawn(rs.getString("dest_target"));
            });
            portal.permission(rs.getString("permission"));
            portal.cooldownSeconds(rs.getInt("cooldown"));
            portal.warmupSeconds(rs.getInt("warmup"));
            portal.safeCheck(rs.getInt("safe") != 0);
            portal.enabled(rs.getInt("enabled") != 0);
            portal.particle(rs.getString("particle"));
            portal.sound(rs.getString("sound"));
            portal.message(rs.getString("message"));
            return portal;
        })) {
            out.put(p.name(), p);
        }
        db.select("SELECT portal, line FROM " + commands + " ORDER BY portal, idx", rs -> {
            Portal p = out.get(rs.getString(1));
            if (p != null) {
                p.commands().add(rs.getString(2));
            }
            return null;
        });
        return out;
    }

    public CompletableFuture<Void> save(Portal p) {
        final String name = p.name();
        final Destination d = p.destination();
        final StoredLocation l = d.location();
        final List<String> lines = new ArrayList<>(p.commands());
        final Object[] values = {name, p.world(), p.minX(), p.minY(), p.minZ(), p.maxX(), p.maxY(), p.maxZ(), d.type().name(), d.target(),
                l == null ? "" : l.world(), l == null ? 0 : l.x(), l == null ? 0 : l.y(), l == null ? 0 : l.z(), l == null ? 0f : l.yaw(),
                l == null ? 0f : l.pitch(), p.permission(), p.cooldownSeconds(), p.warmupSeconds(), p.safeCheck() ? 1 : 0, p.enabled() ? 1 : 0,
                p.particle(), p.sound(), p.message()};
        return db.transactionAsync(c -> {
            try (var st = c.prepareStatement("DELETE FROM " + portals + " WHERE name = ?")) {
                st.setString(1, name);
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("DELETE FROM " + commands + " WHERE portal = ?")) {
                st.setString(1, name);
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + portals + " VALUES (" + "?,".repeat(23) + "?)")) {
                for (int i = 0; i < values.length; i++) {
                    st.setObject(i + 1, values[i]);
                }
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + commands + " (portal, idx, line) VALUES (?,?,?)")) {
                for (int i = 0; i < lines.size(); i++) {
                    st.setString(1, name);
                    st.setInt(2, i);
                    st.setString(3, lines.get(i));
                    st.addBatch();
                }
                st.executeBatch();
            }
            return null;
        });
    }

    public CompletableFuture<Void> delete(String name) {
        return db.transactionAsync(c -> {
            for (String sql : List.of("DELETE FROM " + portals + " WHERE name = ?", "DELETE FROM " + commands + " WHERE portal = ?")) {
                try (var st = c.prepareStatement(sql)) {
                    st.setString(1, name);
                    st.executeUpdate();
                }
            }
            return null;
        });
    }
}
