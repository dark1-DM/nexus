package dev.nexus.structures;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Tables {@code structures_templates} (what is in the template folder), {@code structures_placed} (every structure standing in
 * a world, with its state) and {@code structures_journal} (the blocks each placement replaced, one row per slice).
 */
public final class StructureStore {

    private final DatabaseService db;
    private final String templates;
    private final String placed;
    private final String journal;

    public StructureStore(DatabaseService db) throws SQLException {
        this.db = db;
        this.templates = db.table("structures_templates");
        this.placed = db.table("structures_placed");
        this.journal = db.table("structures_journal");
        db.migrate("structures", List.of(Migration.of(1, "create structure tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + templates + " (id VARCHAR(48) NOT NULL PRIMARY KEY, name VARCHAR(80) NOT NULL, "
                        + "size_x INT NOT NULL, size_y INT NOT NULL, size_z INT NOT NULL, blocks INT NOT NULL, hash VARCHAR(64) NOT NULL, "
                        + "created_by VARCHAR(36) NOT NULL, updated_at BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + placed + " (id " + d.type().autoIncrementPrimaryKey() + ", template VARCHAR(48) NOT NULL, "
                        + "world VARCHAR(64) NOT NULL, x INT NOT NULL, y INT NOT NULL, z INT NOT NULL, rotation INT NOT NULL, mirror INT NOT NULL, "
                        + "width INT NOT NULL, height INT NOT NULL, depth INT NOT NULL, state VARCHAR(12) NOT NULL, source VARCHAR(16) NOT NULL, "
                        + "placed_by VARCHAR(36) NOT NULL, created_at BIGINT NOT NULL, regen_at BIGINT NOT NULL, blocks INT NOT NULL, "
                        + "region VARCHAR(64) NOT NULL)",
                "CREATE INDEX idx_" + placed + "_state ON " + placed + " (state)",
                "CREATE TABLE IF NOT EXISTS " + journal + " (placement_id BIGINT NOT NULL, seq INT NOT NULL, data " + (d.type() == dev.nexus.core.database.DatabaseType.MYSQL ? "LONGBLOB" : "BLOB")
                        + " NOT NULL, PRIMARY KEY (placement_id, seq))"))));
    }

    // ------------------------------------------------------------------ templates

    public record TemplateRow(String id, String name, int sizeX, int sizeY, int sizeZ, int blocks, String hash, String createdBy, long updatedAt) {
    }

    public CompletableFuture<Void> saveTemplate(TemplateRow row) {
        return db.runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement(db.type().upsert(templates, List.of("id"),
                    List.of("id", "name", "size_x", "size_y", "size_z", "blocks", "hash", "created_by", "updated_at")))) {
                DatabaseService.bind(ps, row.id(), row.name(), row.sizeX(), row.sizeY(), row.sizeZ(), row.blocks(), row.hash(), row.createdBy(), row.updatedAt());
                ps.executeUpdate();
            }
        });
    }

    public CompletableFuture<List<TemplateRow>> templateRows() {
        return db.selectAsync("SELECT id, name, size_x, size_y, size_z, blocks, hash, created_by, updated_at FROM " + templates,
                rs -> new TemplateRow(rs.getString(1), rs.getString(2), rs.getInt(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getString(7),
                        rs.getString(8), rs.getLong(9)));
    }

    public CompletableFuture<Integer> deleteTemplate(String id) {
        return db.updateAsync("DELETE FROM " + templates + " WHERE id = ?", id);
    }

    // ------------------------------------------------------------------ placements

    private static final String COLUMNS = "id, template, world, x, y, z, rotation, mirror, width, height, depth, state, source, placed_by, created_at, regen_at, blocks, region";

    private static Placement read(ResultSet rs) throws SQLException {
        return new Placement(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getInt(8),
                rs.getInt(9), rs.getInt(10), rs.getInt(11), rs.getString(12), rs.getString(13), rs.getString(14), rs.getLong(15), rs.getLong(16),
                rs.getInt(17), rs.getString(18));
    }

    /** Inserts a row in state PLACING and returns it with its new id. */
    public CompletableFuture<Placement> insert(Placement p) {
        return db.transactionAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + placed + " (template, world, x, y, z, rotation, mirror, width, height, depth, "
                    + "state, source, placed_by, created_at, regen_at, blocks, region) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                DatabaseService.bind(ps, p.template(), p.world(), p.x(), p.y(), p.z(), p.rotation(), p.mirror(), p.width(), p.height(), p.depth(),
                        p.state(), p.source(), p.placedBy(), p.createdAt(), p.regenAt(), p.blocks(), p.region());
                ps.executeUpdate();
                try (ResultSet keys = ps.getGeneratedKeys()) {
                    long id = keys.next() ? keys.getLong(1) : 0;
                    return new Placement(id, p.template(), p.world(), p.x(), p.y(), p.z(), p.rotation(), p.mirror(), p.width(), p.height(), p.depth(),
                            p.state(), p.source(), p.placedBy(), p.createdAt(), p.regenAt(), p.blocks(), p.region());
                }
            }
        });
    }

    public CompletableFuture<Void> update(Placement p) {
        return db.runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("UPDATE " + placed + " SET state = ?, regen_at = ?, blocks = ?, region = ? WHERE id = ?")) {
                DatabaseService.bind(ps, p.state(), p.regenAt(), p.blocks(), p.region(), p.id());
                ps.executeUpdate();
            }
        });
    }

    /** Every placement that is not undone (undone rows are kept only as history and are not loaded). */
    public CompletableFuture<List<Placement>> active() {
        return db.selectAsync("SELECT " + COLUMNS + " FROM " + placed + " WHERE state <> ? ORDER BY id", StructureStore::read, Placement.UNDONE);
    }

    public CompletableFuture<Void> removeRow(long id) {
        return db.runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("DELETE FROM " + placed + " WHERE id = ?")) {
                DatabaseService.bind(ps, id);
                ps.executeUpdate();
            }
        });
    }

    // ------------------------------------------------------------------ journal

    public CompletableFuture<Void> appendJournal(long id, int seq, byte[] data) {
        return db.runAsync(c -> {
            try (PreparedStatement ps = c.prepareStatement("INSERT INTO " + journal + " (placement_id, seq, data) VALUES (?,?,?)")) {
                ps.setLong(1, id);
                ps.setInt(2, seq);
                ps.setBytes(3, data);
                ps.executeUpdate();
            }
        });
    }

    /** All slices of a placement, highest sequence number first (the order an undo needs). */
    public CompletableFuture<List<byte[]>> journalNewestFirst(long id) {
        return db.queryAsync(c -> {
            List<byte[]> out = new ArrayList<>();
            try (PreparedStatement ps = c.prepareStatement("SELECT data FROM " + journal + " WHERE placement_id = ? ORDER BY seq DESC")) {
                ps.setLong(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(rs.getBytes(1));
                    }
                }
            }
            return out;
        });
    }

    public CompletableFuture<Integer> journalSize(long id) {
        return db.selectOneAsync("SELECT COUNT(*) FROM " + journal + " WHERE placement_id = ?", rs -> rs.getInt(1), id).thenApply(o -> o.orElse(0));
    }

    public CompletableFuture<Integer> clearJournal(long id) {
        return db.updateAsync("DELETE FROM " + journal + " WHERE placement_id = ?", id);
    }
}
