package dev.nexus.claims;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;

/** Claim storage: tables {@code <prefix>claims}, {@code <prefix>claim_chunks} and {@code <prefix>claim_members}. */
public final class ClaimRepository {

    private final DatabaseService db;
    private final Logger log;
    private final String claims;
    private final String chunks;
    private final String members;
    private final String players;
    private final String imports;
    private String subclaims;
    private String subMembers;
    private String transactions;

    public ClaimRepository(DatabaseService db, Logger log) throws SQLException {
        this.db = db;
        this.log = log;
        this.claims = db.table("claims");
        this.chunks = db.table("claim_chunks");
        this.members = db.table("claim_members");
        this.players = db.table("claim_players");
        this.imports = db.table("claim_imports");
        db.migrate("claims", List.of(Migration.of(1, "create claim tables", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + claims + " ("
                        + "id CHAR(36) NOT NULL PRIMARY KEY, "
                        + "owner CHAR(36) NULL, "
                        + "owner_name VARCHAR(16) NULL, "
                        + "name VARCHAR(32) NOT NULL, "
                        + "world VARCHAR(64) NOT NULL, "
                        + "flags VARCHAR(512) NOT NULL, "
                        + "created_at BIGINT NOT NULL)",
                "CREATE TABLE IF NOT EXISTS " + chunks + " ("
                        + "world VARCHAR(64) NOT NULL, "
                        + "x INT NOT NULL, "
                        + "z INT NOT NULL, "
                        + "claim_id CHAR(36) NOT NULL, "
                        + "PRIMARY KEY (world, x, z))",
                "CREATE TABLE IF NOT EXISTS " + members + " ("
                        + "claim_id CHAR(36) NOT NULL, "
                        + "uuid CHAR(36) NOT NULL, "
                        + "name VARCHAR(16) NOT NULL, "
                        + "level VARCHAR(16) NOT NULL, "
                        + "PRIMARY KEY (claim_id, uuid))")),
                Migration.of(2, "claim blocks and imports", db, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + players + " ("
                                + "uuid CHAR(36) NOT NULL PRIMARY KEY, "
                                + "bonus_chunks INT NOT NULL DEFAULT 0, "
                                + "bought_chunks INT NOT NULL DEFAULT 0)",
                        "CREATE TABLE IF NOT EXISTS " + imports + " ("
                                + "source VARCHAR(32) NOT NULL, "
                                + "external_id VARCHAR(64) NOT NULL, "
                                + "claim_id CHAR(36) NOT NULL, "
                                + "imported_at BIGINT NOT NULL, "
                                + "PRIMARY KEY (source, external_id))")),
                Migration.of(3, "sub-claims", db, d -> List.of(
                        "CREATE TABLE IF NOT EXISTS " + d.table("claim_subclaims") + " ("
                                + "id CHAR(36) NOT NULL PRIMARY KEY, "
                                + "claim_id CHAR(36) NOT NULL, "
                                + "name VARCHAR(32) NOT NULL, "
                                + "min_x INT NOT NULL, min_y INT NOT NULL, min_z INT NOT NULL, "
                                + "max_x INT NOT NULL, max_y INT NOT NULL, max_z INT NOT NULL, "
                                + "restricted INT NOT NULL, "
                                + "created_at BIGINT NOT NULL)",
                        "CREATE TABLE IF NOT EXISTS " + d.table("claim_sub_members") + " ("
                                + "sub_id CHAR(36) NOT NULL, "
                                + "uuid CHAR(36) NOT NULL, "
                                + "name VARCHAR(16) NOT NULL, "
                                + "level VARCHAR(16) NOT NULL, "
                                + "PRIMARY KEY (sub_id, uuid))"))));
        this.subclaims = db.table("claim_subclaims");
        this.subMembers = db.table("claim_sub_members");
        this.transactions = db.table("claim_transactions");
        db.migrate("claims-transactions", List.of(Migration.of(1, "durable transaction ids", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + transactions + " ("
                        + "tx_id CHAR(32) NOT NULL PRIMARY KEY, "
                        + "kind VARCHAR(12) NOT NULL, "
                        + "player CHAR(36) NOT NULL, "
                        + "amount DOUBLE NOT NULL, "
                        + "state VARCHAR(10) NOT NULL, "
                        + "detail TEXT NOT NULL, "
                        + "created_at BIGINT NOT NULL, "
                        + "finished_at BIGINT NOT NULL DEFAULT 0)",
                "CREATE INDEX " + d.table("idx_claim_tx_state") + " ON " + transactions + " (state)"))));
    }

    // ------------------------------------------------------------------ durable money transactions
    // The helpers below take the caller's connection: they run inside the money journal's transactions, so the claim rows and the
    // transaction row change together with the journal intent.

    /** Records a money transaction (purchase, refund, bought blocks) under its durable id. */
    public void beginTransaction(java.sql.Connection c, String txId, String kind, UUID player, double amount, String detail) throws SQLException {
        try (var ps = c.prepareStatement("INSERT INTO " + transactions + " (tx_id, kind, player, amount, state, detail, created_at) VALUES (?,?,?,?,'PENDING',?,?)")) {
            ps.setString(1, txId);
            ps.setString(2, kind);
            ps.setString(3, player.toString());
            ps.setDouble(4, amount);
            ps.setString(5, detail);
            ps.setLong(6, System.currentTimeMillis());
            ps.executeUpdate();
        }
    }

    /** Moves a transaction from PENDING to DONE or CANCELLED; false when it was already settled (so a step is never applied twice). */
    public boolean settleTransaction(java.sql.Connection c, String txId, String state) throws SQLException {
        try (var ps = c.prepareStatement("UPDATE " + transactions + " SET state = ?, finished_at = ? WHERE tx_id = ? AND state = 'PENDING'")) {
            ps.setString(1, state);
            ps.setLong(2, System.currentTimeMillis());
            ps.setString(3, txId);
            return ps.executeUpdate() == 1;
        }
    }

    public int pendingTransactions() throws SQLException {
        return db.selectOne("SELECT COUNT(*) FROM " + transactions + " WHERE state = 'PENDING'", rs -> rs.getInt(1)).orElse(0);
    }

    public void insertClaim(java.sql.Connection c, Claim claim) throws SQLException {
        String sql = db.type().upsert(claims, List.of("id"), List.of("id", "owner", "owner_name", "name", "world", "flags", "created_at"));
        try (var ps = c.prepareStatement(sql)) {
            DatabaseService.bind(ps, claim.id(), claim.owner(), claim.ownerName(), claim.name(), claim.world(), claim.flagsString(), claim.createdAt());
            ps.executeUpdate();
        }
    }

    /** Plain INSERT: a chunk that is already stored makes the whole purchase fail instead of being taken over. */
    public void insertChunk(java.sql.Connection c, String claimId, ChunkPos pos) throws SQLException {
        try (var ps = c.prepareStatement("INSERT INTO " + chunks + " (world, x, z, claim_id) VALUES (?,?,?,?)")) {
            ps.setString(1, pos.world());
            ps.setInt(2, pos.x());
            ps.setInt(3, pos.z());
            ps.setString(4, claimId);
            ps.executeUpdate();
        }
    }

    public int countChunks(java.sql.Connection c, String claimId, List<ChunkPos> list) throws SQLException {
        int n = 0;
        for (ChunkPos pos : list) {
            try (var ps = c.prepareStatement("SELECT 1 FROM " + chunks + " WHERE world = ? AND x = ? AND z = ? AND claim_id = ?")) {
                ps.setString(1, pos.world());
                ps.setInt(2, pos.x());
                ps.setInt(3, pos.z());
                ps.setString(4, claimId);
                try (var rs = ps.executeQuery()) {
                    if (rs.next()) {
                        n++;
                    }
                }
            }
        }
        return n;
    }

    /** Puts a chunk row back when a refund was cancelled (the claim row is still there). */
    public void restoreChunk(java.sql.Connection c, String claimId, ChunkPos pos) throws SQLException {
        String sql = db.type().upsert(chunks, List.of("world", "x", "z"), List.of("world", "x", "z", "claim_id"));
        try (var ps = c.prepareStatement(sql)) {
            DatabaseService.bind(ps, pos.world(), pos.x(), pos.z(), claimId);
            ps.executeUpdate();
        }
    }

    /** Deletes the chunk rows of one claim; returns how many existed. */
    public int deleteChunks(java.sql.Connection c, String claimId, List<ChunkPos> list) throws SQLException {
        int n = 0;
        for (ChunkPos pos : list) {
            try (var ps = c.prepareStatement("DELETE FROM " + chunks + " WHERE world = ? AND x = ? AND z = ? AND claim_id = ?")) {
                ps.setString(1, pos.world());
                ps.setInt(2, pos.x());
                ps.setInt(3, pos.z());
                ps.setString(4, claimId);
                n += ps.executeUpdate();
            }
        }
        return n;
    }

    /** Removes a claim row that has no chunks left (used when a purchase that created it is cancelled). */
    public void deleteClaimIfEmpty(java.sql.Connection c, String claimId) throws SQLException {
        try (var ps = c.prepareStatement("DELETE FROM " + claims + " WHERE id = ? AND NOT EXISTS (SELECT 1 FROM " + chunks + " WHERE claim_id = ?)")) {
            ps.setString(1, claimId);
            ps.setString(2, claimId);
            ps.executeUpdate();
        }
    }

    /** Claims whose chunks were all refunded but whose row survived a crash. */
    public int deleteEmptyClaims() throws SQLException {
        return db.update("DELETE FROM " + claims + " WHERE NOT EXISTS (SELECT 1 FROM " + chunks + " WHERE claim_id = " + claims + ".id)");
    }

    public void addBought(java.sql.Connection c, UUID uuid, int amount) throws SQLException {
        try (var ps = c.prepareStatement("SELECT 1 FROM " + players + " WHERE uuid = ?")) {
            DatabaseService.bind(ps, uuid);
            boolean exists;
            try (var rs = ps.executeQuery()) {
                exists = rs.next();
            }
            if (!exists) {
                try (var ins = c.prepareStatement("INSERT INTO " + players + " (uuid, bonus_chunks, bought_chunks) VALUES (?, 0, 0)")) {
                    DatabaseService.bind(ins, uuid);
                    ins.executeUpdate();
                }
            }
        }
        try (var ps = c.prepareStatement("UPDATE " + players + " SET bought_chunks = CASE WHEN bought_chunks + ? < 0 THEN 0 ELSE bought_chunks + ? END WHERE uuid = ?")) {
            DatabaseService.bind(ps, amount, amount, uuid);
            ps.executeUpdate();
        }
    }

    public CompletableFuture<Void> saveSubclaim(SubClaim s) {
        String sql = db.type().upsert(subclaims, List.of("id"), List.of("id", "claim_id", "name", "min_x", "min_y",
                "min_z", "max_x", "max_y", "max_z", "restricted", "created_at"));
        return db.updateAsync(sql, s.id(), s.claimId(), s.name(), s.minX(), s.minY(), s.minZ(), s.maxX(), s.maxY(),
                s.maxZ(), s.restricted() ? 1 : 0, s.createdAt()).thenApply(n -> null);
    }

    public CompletableFuture<Void> deleteSubclaim(SubClaim s) {
        return db.runAsync(conn -> {
            for (String sql : List.of("DELETE FROM " + subMembers + " WHERE sub_id = ?",
                    "DELETE FROM " + subclaims + " WHERE id = ?")) {
                try (var ps = conn.prepareStatement(sql)) {
                    ps.setString(1, s.id());
                    ps.executeUpdate();
                }
            }
        });
    }

    public CompletableFuture<Void> saveSubMember(SubClaim s, Claim.Member m) {
        String sql = db.type().upsert(subMembers, List.of("sub_id", "uuid"), List.of("sub_id", "uuid", "name", "level"));
        return db.updateAsync(sql, s.id(), m.uuid(), m.name(), m.level().name()).thenApply(n -> null);
    }

    public CompletableFuture<Void> removeSubMember(SubClaim s, UUID uuid) {
        return db.updateAsync("DELETE FROM " + subMembers + " WHERE sub_id = ? AND uuid = ?", s.id(), uuid)
                .thenApply(n -> null);
    }

    /** Extra chunks of a player: {bonus (staff), bought}. */
    public CompletableFuture<int[]> loadPlayer(UUID uuid) {
        return db.selectOneAsync("SELECT bonus_chunks, bought_chunks FROM " + players + " WHERE uuid = ?",
                rs -> new int[]{rs.getInt(1), rs.getInt(2)}, uuid).thenApply(o -> o.orElse(new int[]{0, 0}));
    }

    /**
     * Changes bonus or bought chunks in one statement (never below 0) and returns the new {bonus, bought}.
     * {@code set} replaces the value instead of adding to it.
     */
    public CompletableFuture<int[]> changeExtra(UUID uuid, boolean bought, int amount, boolean set) {
        String col = bought ? "bought_chunks" : "bonus_chunks";
        return db.transactionAsync(c -> {
            try (var ps = c.prepareStatement("SELECT 1 FROM " + players + " WHERE uuid = ?")) {
                DatabaseService.bind(ps, uuid);
                boolean exists;
                try (var rs = ps.executeQuery()) {
                    exists = rs.next();
                }
                if (!exists) {
                    try (var ins = c.prepareStatement("INSERT INTO " + players + " (uuid, bonus_chunks, bought_chunks) VALUES (?, 0, 0)")) {
                        DatabaseService.bind(ins, uuid);
                        ins.executeUpdate();
                    }
                }
            }
            String expr = set ? "?" : "CASE WHEN " + col + " + ? < 0 THEN 0 ELSE " + col + " + ? END";
            try (var ps = c.prepareStatement("UPDATE " + players + " SET " + col + " = " + expr + " WHERE uuid = ?")) {
                if (set) {
                    DatabaseService.bind(ps, Math.max(0, amount), uuid);
                } else {
                    DatabaseService.bind(ps, amount, amount, uuid);
                }
                ps.executeUpdate();
            }
            try (var ps = c.prepareStatement("SELECT bonus_chunks, bought_chunks FROM " + players + " WHERE uuid = ?")) {
                DatabaseService.bind(ps, uuid);
                try (var rs = ps.executeQuery()) {
                    rs.next();
                    return new int[]{rs.getInt(1), rs.getInt(2)};
                }
            }
        });
    }

    /** External ids already imported from {@code source} (e.g. GriefPrevention claim ids). */
    public CompletableFuture<java.util.Set<String>> importedIds(String source) {
        return db.selectAsync("SELECT external_id FROM " + imports + " WHERE source = ?", rs -> rs.getString(1), source)
                .thenApply(java.util.HashSet::new);
    }

    public CompletableFuture<Void> markImported(String source, String externalId, String claimId) {
        return db.updateAsync("INSERT INTO " + imports + " (source, external_id, claim_id, imported_at) VALUES (?, ?, ?, ?)",
                source, externalId, claimId, System.currentTimeMillis()).thenApply(n -> null);
    }

    /** Loads every claim with its chunks and members (once, on enable). */
    public List<Claim> loadAll(Map<ClaimFlag, Boolean> defaultFlags) throws SQLException {
        Map<String, Claim> byId = new LinkedHashMap<>();
        for (Object[] row : db.select("SELECT * FROM " + claims + " ORDER BY created_at", rs -> new Object[]{
                rs.getString("id"), rs.getString("owner"), rs.getString("owner_name"), rs.getString("name"),
                rs.getString("world"), rs.getString("flags"), rs.getLong("created_at")})) {
            String owner = (String) row[1];
            Claim c = new Claim((String) row[0], owner == null ? null : UUID.fromString(owner), (String) row[2],
                    (String) row[3], (String) row[4], (Long) row[6]);
            c.parseFlags((String) row[5], defaultFlags);
            byId.put(c.id(), c);
        }
        for (Object[] row : db.select("SELECT * FROM " + chunks, rs -> new Object[]{
                rs.getString("claim_id"), rs.getString("world"), rs.getInt("x"), rs.getInt("z")})) {
            Claim c = byId.get((String) row[0]);
            if (c == null) {
                log.warning("Claimed chunk " + row[1] + " " + row[2] + "," + row[3] + " belongs to a missing claim; ignored.");
                continue;
            }
            c.addChunk(new ChunkPos((String) row[1], (Integer) row[2], (Integer) row[3]));
        }
        for (Object[] row : db.select("SELECT * FROM " + members, rs -> new Object[]{
                rs.getString("claim_id"), rs.getString("uuid"), rs.getString("name"), rs.getString("level")})) {
            Claim c = byId.get((String) row[0]);
            TrustLevel level = TrustLevel.parse((String) row[3]);
            if (c != null && level != null) {
                c.putMember(new Claim.Member(UUID.fromString((String) row[1]), (String) row[2], level));
            }
        }
        Map<String, SubClaim> subs = new LinkedHashMap<>();
        for (SubClaim sub : db.select("SELECT * FROM " + subclaims + " ORDER BY created_at", rs -> new SubClaim(
                rs.getString("id"), rs.getString("claim_id"), rs.getString("name"), rs.getInt("min_x"),
                rs.getInt("min_y"), rs.getInt("min_z"), rs.getInt("max_x"), rs.getInt("max_y"), rs.getInt("max_z"),
                rs.getInt("restricted") != 0, rs.getLong("created_at")))) {
            Claim c = byId.get(sub.claimId());
            if (c != null) {
                c.addSubclaim(sub);
                subs.put(sub.id(), sub);
            }
        }
        for (Object[] row : db.select("SELECT * FROM " + subMembers, rs -> new Object[]{
                rs.getString("sub_id"), rs.getString("uuid"), rs.getString("name"), rs.getString("level")})) {
            SubClaim sub = subs.get((String) row[0]);
            TrustLevel level = TrustLevel.parse((String) row[3]);
            if (sub != null && level != null) {
                sub.putMember(new Claim.Member(UUID.fromString((String) row[1]), (String) row[2], level));
            }
        }
        return List.copyOf(byId.values());
    }

    public CompletableFuture<Void> saveClaim(Claim c) {
        String sql = db.type().upsert(claims, List.of("id"),
                List.of("id", "owner", "owner_name", "name", "world", "flags", "created_at"));
        return db.updateAsync(sql, c.id(), c.owner(), c.ownerName(), c.name(), c.world(), c.flagsString(), c.createdAt())
                .thenApply(n -> null);
    }

    public CompletableFuture<Void> addChunk(Claim c, ChunkPos pos) {
        String sql = db.type().upsert(chunks, List.of("world", "x", "z"), List.of("world", "x", "z", "claim_id"));
        return db.updateAsync(sql, pos.world(), pos.x(), pos.z(), c.id()).thenApply(n -> null);
    }

    public CompletableFuture<Void> removeChunk(ChunkPos pos) {
        return db.updateAsync("DELETE FROM " + chunks + " WHERE world = ? AND x = ? AND z = ?", pos.world(), pos.x(), pos.z())
                .thenApply(n -> null);
    }

    public CompletableFuture<Void> saveMember(Claim c, Claim.Member m) {
        String sql = db.type().upsert(members, List.of("claim_id", "uuid"), List.of("claim_id", "uuid", "name", "level"));
        return db.updateAsync(sql, c.id(), m.uuid(), m.name(), m.level().name()).thenApply(n -> null);
    }

    public CompletableFuture<Void> removeMember(Claim c, UUID uuid) {
        return db.updateAsync("DELETE FROM " + members + " WHERE claim_id = ? AND uuid = ?", c.id(), uuid).thenApply(n -> null);
    }

    public CompletableFuture<Void> deleteClaim(Claim c) {
        return db.runAsync(conn -> {
            for (String sql : List.of("DELETE FROM " + chunks + " WHERE claim_id = ?",
                    "DELETE FROM " + members + " WHERE claim_id = ?",
                    "DELETE FROM " + subMembers + " WHERE sub_id IN (SELECT id FROM " + subclaims + " WHERE claim_id = ?)",
                    "DELETE FROM " + subclaims + " WHERE claim_id = ?",
                    "DELETE FROM " + claims + " WHERE id = ?")) {
                try (var ps = conn.prepareStatement(sql)) {
                    ps.setString(1, c.id());
                    ps.executeUpdate();
                }
            }
        });
    }
}
