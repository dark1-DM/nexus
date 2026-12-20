package dev.nexus.npc;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;
import dev.nexus.core.util.StoredLocation;
import org.bukkit.entity.EntityType;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Tables {@code npc_npcs} and {@code npc_actions}. */
public final class NpcStore {

    private final DatabaseService db;
    private final String npcs;
    private final String actions;

    public NpcStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.npcs = db.table("npc_npcs");
        this.actions = db.table("npc_actions");
        db.migrate("npc", List.of(Migration.of(1, "create npc tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + npcs + " (id VARCHAR(32) NOT NULL PRIMARY KEY, kind VARCHAR(8) NOT NULL, mob_type VARCHAR(40) NOT NULL, "
                        + "world VARCHAR(64) NOT NULL, x DOUBLE NOT NULL, y DOUBLE NOT NULL, z DOUBLE NOT NULL, yaw FLOAT NOT NULL, pitch FLOAT NOT NULL, "
                        + "display_name VARCHAR(200) NOT NULL, skin VARCHAR(2000) NOT NULL, permission VARCHAR(100) NOT NULL, look INT NOT NULL, "
                        + "animation VARCHAR(16) NOT NULL, anim_seconds INT NOT NULL, enabled INT NOT NULL, citizens_id VARCHAR(32) NOT NULL, "
                        + "gear VARCHAR(300) NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + actions + " (npc VARCHAR(32) NOT NULL, idx INT NOT NULL, line VARCHAR(256) NOT NULL, PRIMARY KEY (npc, idx))"))));
    }

    public Map<String, Npc> loadAll() throws SQLException {
        Map<String, Npc> out = new LinkedHashMap<>();
        for (Npc n : db.select("SELECT * FROM " + npcs + " ORDER BY id", rs -> {
            Npc npc = new Npc(rs.getString("id"), new StoredLocation(rs.getString("world"), rs.getDouble("x"), rs.getDouble("y"),
                    rs.getDouble("z"), rs.getFloat("yaw"), rs.getFloat("pitch")), rs.getString("display_name"));
            npc.kind(rs.getString("kind").equals("MOB") ? Npc.Kind.MOB : Npc.Kind.PLAYER);
            try {
                npc.mobType(EntityType.valueOf(rs.getString("mob_type")));
            } catch (IllegalArgumentException e) {
                npc.mobType(EntityType.VILLAGER);
            }
            npc.skin(rs.getString("skin"));
            npc.permission(rs.getString("permission"));
            npc.lookAtPlayers(rs.getInt("look") != 0);
            try {
                npc.animation(Npc.Animation.valueOf(rs.getString("animation")));
            } catch (IllegalArgumentException e) {
                npc.animation(Npc.Animation.NONE);
            }
            npc.animationSeconds(rs.getInt("anim_seconds"));
            npc.enabled(rs.getInt("enabled") != 0);
            npc.citizensId(rs.getString("citizens_id"));
            String[] gear = rs.getString("gear").split(",", -1);
            for (int i = 0; i < Math.min(gear.length, 5); i++) {
                npc.gear()[i] = gear[i];
            }
            return npc;
        })) {
            out.put(n.id(), n);
        }
        db.select("SELECT npc, line FROM " + actions + " ORDER BY npc, idx", rs -> {
            Npc n = out.get(rs.getString(1));
            if (n != null) {
                n.actions().add(rs.getString(2));
            }
            return null;
        });
        return out;
    }

    public CompletableFuture<Void> save(Npc n) {
        final String id = n.id();
        final StoredLocation l = n.location();
        final List<String> lines = new ArrayList<>(n.actions());
        final Object[] v = {id, n.kind().name(), n.mobType().name(), l.world(), l.x(), l.y(), l.z(), l.yaw(), l.pitch(), n.displayName(), n.skin(),
                n.permission(), n.lookAtPlayers() ? 1 : 0, n.animation().name(), n.animationSeconds(), n.enabled() ? 1 : 0, n.citizensId(),
                String.join(",", n.gear())};
        return db.transactionAsync(c -> {
            for (String sql : List.of("DELETE FROM " + npcs + " WHERE id = ?", "DELETE FROM " + actions + " WHERE npc = ?")) {
                try (var st = c.prepareStatement(sql)) {
                    st.setString(1, id);
                    st.executeUpdate();
                }
            }
            try (var st = c.prepareStatement("INSERT INTO " + npcs + " VALUES (" + "?,".repeat(17) + "?)")) {
                for (int i = 0; i < v.length; i++) {
                    st.setObject(i + 1, v[i]);
                }
                st.executeUpdate();
            }
            try (var st = c.prepareStatement("INSERT INTO " + actions + " (npc, idx, line) VALUES (?,?,?)")) {
                for (int i = 0; i < lines.size(); i++) {
                    st.setString(1, id);
                    st.setInt(2, i);
                    st.setString(3, lines.get(i));
                    st.addBatch();
                }
                st.executeBatch();
            }
            return null;
        });
    }

    public CompletableFuture<Void> delete(String id) {
        return db.transactionAsync(c -> {
            for (String sql : List.of("DELETE FROM " + npcs + " WHERE id = ?", "DELETE FROM " + actions + " WHERE npc = ?")) {
                try (var st = c.prepareStatement(sql)) {
                    st.setString(1, id);
                    st.executeUpdate();
                }
            }
            return null;
        });
    }
}
