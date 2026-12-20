package dev.nexus.claims;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.ledger.LedgerService.Leg;
import dev.nexus.core.ledger.MoneyJournal;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Every money move of NexusClaims (buying chunks, buying claim blocks, refunds for unclaiming) goes through here, as one
 * {@link MoneyJournal} entry with a durable transaction id.
 * <p>
 * The claim rows change in the same database transaction as the journal intent (purchases write the new chunks, refunds
 * delete them, block purchases add the blocks), then the money moves, then the intent is closed. A crash anywhere in between
 * is settled by journal recovery: if the ledger stored the money move the rows stay, if not they are put back. A refund is
 * only paid when its chunk rows were deleted by the very same transaction, so the same chunk can never be refunded twice.
 */
final class ClaimMoney {

    static final String SCOPE = "claims";

    /** One chunk that a purchase adds: the claim it joins (or creates) and whether the claim row is new. */
    record Added(Claim claim, ChunkPos pos, boolean created) {
    }

    enum Refund { PAID, NOTHING_TO_PAY, FAILED }

    private final NexusAPI nexus;
    private final ClaimRepository repo;
    private final Logger log;
    /** Set when recovery changed rows behind the in-memory index; the service reloads at the next sweep. */
    private volatile boolean stale;
    private final ThreadLocal<Boolean> direct = ThreadLocal.withInitial(() -> false);

    ClaimMoney(NexusAPI nexus, ClaimRepository repo, Logger log) {
        this.nexus = nexus;
        this.repo = repo;
        this.log = log;
    }

    boolean stale() {
        return stale;
    }

    void fresh() {
        stale = false;
    }

    private static String newTx() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    private void touched() {
        if (!direct.get()) {
            stale = true; // recovery, not a call we are waiting for
        }
    }

    void register() {
        nexus.journal().register(SCOPE, "purchase", new MoneyJournal.Handler() {
            @Override
            public void commit(java.sql.Connection c, MoneyJournal.Entry e) throws SQLException {
                if (repo.settleTransaction(c, txOf(e), "DONE")) {
                    touched();
                }
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                undoPurchase(e);
            }
        });
        nexus.journal().register(SCOPE, "refund", new MoneyJournal.Handler() {
            @Override
            public void commit(java.sql.Connection c, MoneyJournal.Entry e) throws SQLException {
                repo.settleTransaction(c, txOf(e), "DONE");
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                undoRefund(e);
            }
        });
        nexus.journal().register(SCOPE, "blocks", new MoneyJournal.Handler() {
            @Override
            public void commit(java.sql.Connection c, MoneyJournal.Entry e) throws SQLException {
                repo.settleTransaction(c, txOf(e), "DONE");
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                undoBlocks(e);
            }
        });
    }

    void unregister() {
        nexus.journal().unregister(SCOPE);
    }

    private static String txOf(MoneyJournal.Entry e) {
        int nl = e.data().indexOf('\n');
        return nl < 0 ? e.data() : e.data().substring(0, nl);
    }

    private static List<String[]> rows(MoneyJournal.Entry e) {
        List<String[]> out = new ArrayList<>();
        String[] lines = e.data().split("\n");
        for (int i = 1; i < lines.length; i++) {
            if (!lines[i].isBlank()) {
                out.add(lines[i].split("\\|", -1));
            }
        }
        return out;
    }

    /** Settles intents a crash left open. Blocking. */
    int recover() {
        return nexus.journal().recover(SCOPE);
    }

    // ------------------------------------------------------------------ purchases

    /**
     * Pays {@code cost} and stores the claim rows of {@code added} in one unit. Returns "" on success, otherwise the reason
     * (the ledger's text, usually "Insufficient funds"). Blocking: the caller is on the main thread and holds the claim state.
     */
    String purchase(UUID player, double cost, List<Added> added) {
        String tx = newTx();
        StringBuilder data = new StringBuilder(tx);
        for (Added a : added) {
            data.append('\n').append(a.claim().id()).append('|').append(a.created() ? 1 : 0).append('|').append(a.pos().world()).append('|')
                    .append(a.pos().x()).append('|').append(a.pos().z());
        }
        direct.set(true);
        try {
            var out = nexus.journal().runNow(SCOPE, "purchase", data.toString(), "claim purchase", List.of(new Leg(player, -cost)), c -> {
                repo.beginTransaction(c, tx, "PURCHASE", player, cost, "chunks=" + added.size());
                java.util.Set<String> inserted = new java.util.HashSet<>();
                for (Added a : added) {
                    if (a.created() && inserted.add(a.claim().id())) {
                        repo.insertClaim(c, a.claim());
                    }
                }
                for (Added a : added) {
                    repo.insertChunk(c, a.claim().id(), a.pos());
                }
                return true;
            });
            return out.ok() ? "" : out.error() == null ? "failed" : out.error();
        } finally {
            direct.set(false);
        }
    }

    private void undoPurchase(MoneyJournal.Entry e) {
        try {
            nexus.database().transaction(c -> {
                java.util.Set<String> created = new java.util.LinkedHashSet<>();
                for (String[] r : rows(e)) {
                    repo.deleteChunks(c, r[0], List.of(new ChunkPos(r[2], Integer.parseInt(r[3]), Integer.parseInt(r[4]))));
                    if (r[1].equals("1")) {
                        created.add(r[0]);
                    }
                }
                for (String id : created) {
                    repo.deleteClaimIfEmpty(c, id);
                }
                repo.settleTransaction(c, txOf(e), "CANCELLED");
                return null;
            });
            touched();
        } catch (SQLException ex) {
            log.log(Level.SEVERE, "Could not undo claim purchase " + txOf(e) + "; its chunk rows may remain without a payment", ex);
        }
    }

    // ------------------------------------------------------------------ refunds

    /**
     * Pays the refund for {@code chunks} of {@code claim}. The chunk rows are deleted in the transaction that opens the journal
     * intent, so a second refund for the same chunks finds no rows and pays nothing.
     */
    Refund refund(UUID owner, double amount, Claim claim, List<ChunkPos> chunks) {
        String tx = newTx();
        StringBuilder data = new StringBuilder(tx);
        for (ChunkPos pos : chunks) {
            data.append('\n').append(claim.id()).append("|0|").append(pos.world()).append('|').append(pos.x()).append('|').append(pos.z());
        }
        direct.set(true);
        try {
            var out = nexus.journal().runNow(SCOPE, "refund", data.toString(), "claim refund", List.of(new Leg(owner, amount)), c -> {
                if (repo.countChunks(c, claim.id(), chunks) != chunks.size()) {
                    return false;
                }
                if (repo.deleteChunks(c, claim.id(), chunks) != chunks.size()) {
                    throw new SQLException("chunk rows changed during the refund");
                }
                repo.beginTransaction(c, tx, "REFUND", owner, amount, "chunks=" + chunks.size());
                return true;
            });
            if (out.ok()) {
                return Refund.PAID;
            }
            return "refused".equals(out.error()) ? Refund.NOTHING_TO_PAY : Refund.FAILED;
        } finally {
            direct.set(false);
        }
    }

    private void undoRefund(MoneyJournal.Entry e) {
        try {
            nexus.database().transaction(c -> {
                for (String[] r : rows(e)) {
                    repo.restoreChunk(c, r[0], new ChunkPos(r[2], Integer.parseInt(r[3]), Integer.parseInt(r[4])));
                }
                repo.settleTransaction(c, txOf(e), "CANCELLED");
                return null;
            });
            touched();
        } catch (SQLException ex) {
            log.log(Level.SEVERE, "Could not put back the chunks of refund " + txOf(e), ex);
        }
    }

    // ------------------------------------------------------------------ claim blocks

    /** Buys {@code amount} claim blocks for {@code total}. Completes with "" on success, else the reason. */
    CompletableFuture<String> blocks(UUID player, int amount, double total) {
        String tx = newTx();
        String data = tx + "\n" + player + "|" + amount;
        return nexus.journal().run(SCOPE, "blocks", data, "claim blocks", List.of(new Leg(player, -total)), c -> {
            repo.beginTransaction(c, tx, "BLOCKS", player, total, "blocks=" + amount);
            repo.addBought(c, player, amount);
            return true;
        }).thenApply(out -> out.ok() ? "" : out.error() == null ? "failed" : out.error());
    }

    private void undoBlocks(MoneyJournal.Entry e) {
        try {
            nexus.database().transaction(c -> {
                for (String[] r : rows(e)) {
                    repo.addBought(c, UUID.fromString(r[0]), -Integer.parseInt(r[1]));
                }
                repo.settleTransaction(c, txOf(e), "CANCELLED");
                return null;
            });
        } catch (SQLException ex) {
            log.log(Level.SEVERE, "Could not take back the claim blocks of " + txOf(e), ex);
        }
    }
}
