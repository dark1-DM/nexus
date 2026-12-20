package dev.nexus.magic;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Tables {@code magic_players} (mana and selected slot), {@code magic_mastery} (one row per learned spell, which is also the
 * once-only guard: the primary key is player and spell) and {@code magic_loadouts}.
 */
public final class MagicStore {

    public static final class Data {
        public double mana = -1;
        public int selected;
        public long updatedAt;
        public final java.util.Map<String, long[]> spells = new java.util.HashMap<>(); // spell -> {casts, learnedAt}
        public final String[] loadout = new String[6];
    }

    private final DatabaseService db;
    private final String players;
    private final String mastery;
    private final String loadouts;

    public MagicStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.players = db.table("magic_players");
        this.mastery = db.table("magic_mastery");
        this.loadouts = db.table("magic_loadouts");
        db.migrate("magic", List.of(Migration.of(1, "create magic tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + players + " (uuid CHAR(36) NOT NULL PRIMARY KEY, mana DOUBLE NOT NULL, selected INT NOT NULL DEFAULT 0, updated_at BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + mastery + " (uuid CHAR(36) NOT NULL, spell VARCHAR(24) NOT NULL, casts BIGINT NOT NULL DEFAULT 0, learned_at BIGINT NOT NULL, PRIMARY KEY (uuid, spell))",
                "CREATE TABLE IF NOT EXISTS " + loadouts + " (uuid CHAR(36) NOT NULL, slot INT NOT NULL, spell VARCHAR(24) NOT NULL, PRIMARY KEY (uuid, slot))"))));
    }

    public CompletableFuture<Data> load(UUID uuid) {
        return db.forPlayer(uuid).queryAsync(conn -> {
            Data data = new Data();
            try (var ps = conn.prepareStatement("SELECT mana, selected, updated_at FROM " + players + " WHERE uuid = ?")) {
                DatabaseService.bind(ps, uuid.toString());
                try (var rs = ps.executeQuery()) {
                    if (rs.next()) {
                        data.mana = rs.getDouble(1);
                        data.selected = rs.getInt(2);
                        data.updatedAt = rs.getLong(3);
                    }
                }
            }
            try (var ps = conn.prepareStatement("SELECT spell, casts, learned_at FROM " + mastery + " WHERE uuid = ?")) {
                DatabaseService.bind(ps, uuid.toString());
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        data.spells.put(rs.getString(1), new long[]{rs.getLong(2), rs.getLong(3)});
                    }
                }
            }
            try (var ps = conn.prepareStatement("SELECT slot, spell FROM " + loadouts + " WHERE uuid = ?")) {
                DatabaseService.bind(ps, uuid.toString());
                try (var rs = ps.executeQuery()) {
                    while (rs.next()) {
                        int slot = rs.getInt(1);
                        if (slot >= 0 && slot < data.loadout.length) {
                            data.loadout[slot] = rs.getString(2);
                        }
                    }
                }
            }
            return data;
        });
    }

    /** Records that a spell is known. True only when this call created the row; false when it was known already (any server). */
    public CompletableFuture<Boolean> learn(UUID uuid, String spell) {
        return db.transactionAsync(c -> {
            try (var st = c.prepareStatement("SELECT 1 FROM " + mastery + " WHERE uuid = ? AND spell = ?")) {
                st.setString(1, uuid.toString());
                st.setString(2, spell);
                try (var rs = st.executeQuery()) {
                    if (rs.next()) {
                        return false;
                    }
                }
            }
            try (var st = c.prepareStatement("INSERT INTO " + mastery + " (uuid, spell, casts, learned_at) VALUES (?,?,0,?)")) {
                st.setString(1, uuid.toString());
                st.setString(2, spell);
                st.setLong(3, System.currentTimeMillis());
                st.executeUpdate();
                return true;
            }
        });
    }

    public CompletableFuture<Void> unlearn(UUID uuid, String spell) {
        return db.forPlayer(uuid).runAsync(conn -> {
            try (var ps = conn.prepareStatement("DELETE FROM " + mastery + " WHERE uuid = ? AND spell = ?")) {
                DatabaseService.bind(ps, uuid.toString(), spell);
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> saveCasts(UUID uuid, String spell, long casts) {
        return db.forPlayer(uuid).runAsync(conn -> {
            try (var ps = conn.prepareStatement("UPDATE " + mastery + " SET casts = ? WHERE uuid = ? AND spell = ?")) {
                DatabaseService.bind(ps, casts, uuid.toString(), spell);
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> savePlayer(UUID uuid, double mana, int selected) {
        return db.forPlayer(uuid).runAsync(conn -> {
            try (var ps = conn.prepareStatement(db.type().upsert(players, List.of("uuid"), List.of("uuid", "mana", "selected", "updated_at")))) {
                DatabaseService.bind(ps, uuid.toString(), mana, selected, System.currentTimeMillis());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> saveLoadout(UUID uuid, String[] loadout) {
        String[] copy = loadout.clone();
        return db.forPlayer(uuid).runAsync(conn -> {
            try (var del = conn.prepareStatement("DELETE FROM " + loadouts + " WHERE uuid = ?")) {
                DatabaseService.bind(del, uuid.toString());
                del.executeUpdate();
            }
            for (int i = 0; i < copy.length; i++) {
                if (copy[i] != null) {
                    try (var ins = conn.prepareStatement("INSERT INTO " + loadouts + " (uuid, slot, spell) VALUES (?,?,?)")) {
                        DatabaseService.bind(ins, uuid.toString(), i, copy[i]);
                        ins.executeUpdate();
                    }
                }
            }
        });
    }
}
