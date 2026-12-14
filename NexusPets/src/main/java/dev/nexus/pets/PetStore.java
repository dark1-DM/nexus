package dev.nexus.pets;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Tables {@code pets_owned}, {@code pets_active} (one row per owner: which pet is out and its behaviour) and {@code pets_stable} (bought extra slots). */
public final class PetStore {

    public static final class Loaded {
        public final List<PetData> pets = new ArrayList<>();
        public long activeId;
        public String mode = "follow";
        public int extraSlots;
    }

    private final DatabaseService db;
    private final String owned;
    private final String active;
    private final String stable;

    public PetStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.owned = db.table("pets_owned");
        this.active = db.table("pets_active");
        this.stable = db.table("pets_stable");
        db.migrate("pets", List.of(Migration.of(1, "create pet tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + owned + " (id " + d.type().autoIncrementPrimaryKey() + ", owner CHAR(36) NOT NULL, species VARCHAR(32) NOT NULL, "
                        + "name VARCHAR(32) NOT NULL, level INT NOT NULL, xp BIGINT NOT NULL, happiness INT NOT NULL, skin VARCHAR(32) NOT NULL, "
                        + "created_at BIGINT NOT NULL, downed_until BIGINT NOT NULL DEFAULT 0, last_fed BIGINT NOT NULL DEFAULT 0)",
                "CREATE INDEX idx_" + owned + "_owner ON " + owned + " (owner)",
                "CREATE TABLE IF NOT EXISTS " + active + " (owner CHAR(36) NOT NULL PRIMARY KEY, pet_id BIGINT NOT NULL, mode VARCHAR(12) NOT NULL, updated_at BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + stable + " (owner CHAR(36) NOT NULL PRIMARY KEY, extra_slots INT NOT NULL, updated_at BIGINT NOT NULL)"))));
    }

    public CompletableFuture<Loaded> load(UUID owner) {
        return db.forPlayer(owner).queryAsync(c -> {
            Loaded out = new Loaded();
            try (PreparedStatement ps = c.prepareStatement("SELECT id, species, name, level, xp, happiness, skin, created_at, downed_until, last_fed FROM " + owned + " WHERE owner = ? ORDER BY id")) {
                ps.setString(1, owner.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.pets.add(new PetData(rs.getLong(1), owner, rs.getString(2), rs.getString(3), rs.getInt(4), rs.getLong(5), rs.getInt(6), rs.getString(7),
                                rs.getLong(8), rs.getLong(9), rs.getLong(10)));
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT pet_id, mode FROM " + active + " WHERE owner = ?")) {
                ps.setString(1, owner.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        out.activeId = rs.getLong(1);
                        out.mode = rs.getString(2);
                    }
                }
            }
            try (PreparedStatement ps = c.prepareStatement("SELECT extra_slots FROM " + stable + " WHERE owner = ?")) {
                ps.setString(1, owner.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        out.extraSlots = rs.getInt(1);
                    }
                }
            }
            return out;
        });
    }

    public CompletableFuture<Long> insert(PetData p) {
        return db.forPlayer(p.owner).queryAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + owned + " (owner, species, name, level, xp, happiness, skin, created_at, downed_until, last_fed) "
                    + "VALUES (?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                DatabaseService.bind(ps, p.owner.toString(), p.species, p.name, p.level, p.xp, p.happiness, p.skin, p.createdAt, p.downedUntil, p.lastFed);
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    return keys.next() ? keys.getLong(1) : 0L;
                }
            }
        });
    }

    public CompletableFuture<Void> save(PetData p) {
        return db.forPlayer(p.owner).runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + owned + " SET species = ?, name = ?, level = ?, xp = ?, happiness = ?, skin = ?, downed_until = ?, last_fed = ? WHERE id = ?")) {
                DatabaseService.bind(ps, p.species, p.name, p.level, p.xp, p.happiness, p.skin, p.downedUntil, p.lastFed, p.id);
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> delete(UUID owner, long id) {
        return db.forPlayer(owner).runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + owned + " WHERE id = ? AND owner = ?")) {
                DatabaseService.bind(ps, id, owner.toString());
                ps.executeUpdate();
            }
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + active + " WHERE owner = ? AND pet_id = ?")) {
                DatabaseService.bind(ps, owner.toString(), id);
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> saveActive(UUID owner, long petId, String mode) {
        return db.forPlayer(owner).runAsync(c -> {
            if (petId <= 0) {
                try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + active + " WHERE owner = ?")) {
                    DatabaseService.bind(ps, owner.toString());
                    ps.executeUpdate();
                }
                return;
            }
            try (PreparedStatement ps = c.prepareStatement(db.type().upsert(active, List.of("owner"), List.of("owner", "pet_id", "mode", "updated_at")))) {
                DatabaseService.bind(ps, owner.toString(), petId, mode, System.currentTimeMillis());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<Void> saveSlots(UUID owner, int extra) {
        return db.forPlayer(owner).runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement(db.type().upsert(stable, List.of("owner"), List.of("owner", "extra_slots", "updated_at")))) {
                DatabaseService.bind(ps, owner.toString(), extra, System.currentTimeMillis());
                ps.executeUpdate();
            }
        });
    }
}
