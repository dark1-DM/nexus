package dev.nexus.core.ledger;

import dev.nexus.core.database.DatabaseService;
import dev.nexus.core.database.Migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Crash-safe link between a money move in the ledger and the plugin's own rows (a bank balance, shop stock, a contract state).
 * <p>
 * The two live in different stores, so one transaction cannot cover both. The journal does it in steps: write an intent row,
 * move the money, make that move durable ({@link LedgerService#sync()}), then in ONE database transaction run the plugin's
 * {@link Handler#commit commit} and mark the intent done. After a crash {@link #recover(String)} looks at every intent that is
 * still open and asks the ledger whether its move was stored ({@link LedgerService#applied(String)}): if yes the commit is run
 * now, if no the intent is cancelled and {@link Handler#rollback} runs. Money is therefore never moved without the plugin row
 * following, and never the other way round. With a ledger that cannot answer, recovery leaves the intent open and logs it.
 *
 * @since API 10
 */
public final class MoneyJournal {

    /** What a plugin does for one kind of intent. */
    public interface Handler {
        /** Runs inside the transaction that marks the intent done. Throw to roll back (the intent stays open and is retried by recovery). */
        void commit(Connection c, Entry entry) throws SQLException;

        /** The money was not moved (failed or never stored). Runs after the intent is marked failed. */
        default void rollback(Entry entry) {
        }
    }

    /**
     * Plugin rows that must change together with the intent row, before any money moves (for example taking the amount off a
     * bank balance with a guarded UPDATE). Return false to refuse: nothing is written and no money moves.
     */
    @FunctionalInterface
    public interface Prepare {
        boolean prepare(Connection c) throws SQLException;
    }

    public record Entry(long id, String scope, String key, String kind, String data, long createdAt) {
    }

    public record Outcome(boolean ok, String error, long id) {
    }

    /** Fault injection for crash tests only: -Dnexus.journal.delay-before-move-ms / -Dnexus.journal.delay-after-move-ms widen the two crash windows. Both default to 0. */
    private static final long DELAY_BEFORE = Long.getLong("nexus.journal.delay-before-move-ms", 0L);
    private static final long DELAY_AFTER = Long.getLong("nexus.journal.delay-after-move-ms", 0L);

    private static void pause(long ms) {
        if (ms > 0) {
            try {
                Thread.sleep(ms);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private final DatabaseService db;
    private final LedgerService ledger;
    private final Logger log;
    private final String table;
    private final Map<String, Handler> handlers = new ConcurrentHashMap<>();
    /** Keys of moves this JVM is working on right now: recovery must never touch them. */
    private final java.util.Set<String> inflight = ConcurrentHashMap.newKeySet();
    private final ExecutorService pool = Executors.newFixedThreadPool(4, r -> {
        Thread t = new Thread(r, "nexus-money-journal");
        t.setDaemon(true);
        return t;
    });

    public MoneyJournal(DatabaseService db, LedgerService ledger, Logger log) throws SQLException {
        this.db = db;
        this.ledger = ledger;
        this.log = log;
        this.table = db.table("money_journal");
        db.migrate("core-money-journal", List.of(Migration.of(1, "money journal", db, d -> List.of(
                "CREATE TABLE IF NOT EXISTS " + table + " (id " + d.type().autoIncrementPrimaryKey() + ", scope VARCHAR(48) NOT NULL, "
                        + "jkey VARCHAR(100) NOT NULL, kind VARCHAR(48) NOT NULL, data TEXT NOT NULL, state VARCHAR(10) NOT NULL, "
                        + "created_at BIGINT NOT NULL, finished_at BIGINT NOT NULL DEFAULT 0, note VARCHAR(190) NOT NULL DEFAULT '')",
                "CREATE INDEX " + d.table("idx_money_journal_state") + " ON " + table + " (scope, state)"))));
    }

    /** Registers what happens for the intents of {@code scope + ":" + kind}. */
    public void register(String scope, String kind, Handler handler) {
        handlers.put(scope + ":" + kind, handler);
    }

    public void unregister(String scope) {
        handlers.keySet().removeIf(k -> k.startsWith(scope + ":"));
    }

    /** True when a crash can never leave only part of a move (NexusEconomy installed). */
    public boolean durable() {
        return ledger.atomic();
    }

    public void shutdown() {
        pool.shutdown();
    }

    /**
     * Records the intent, moves the money, then commits. Completes off the main thread.
     *
     * @param data free text the handler needs (ids, amounts); kept with the intent row
     */
    public CompletableFuture<Outcome> run(String scope, String kind, String data, String reason, List<LedgerService.Leg> legs) {
        return run(scope, kind, data, reason, legs, null);
    }

    /** Like {@link #run(String, String, String, String, List)} with plugin rows written in the same transaction as the intent. */
    public CompletableFuture<Outcome> run(String scope, String kind, String data, String reason, List<LedgerService.Leg> legs, Prepare prepare) {
        return CompletableFuture.supplyAsync(() -> runNow(scope, kind, data, reason, legs, prepare), pool);
    }

    /** Blocking form of {@link #run}. */
    public Outcome runNow(String scope, String kind, String data, String reason, List<LedgerService.Leg> legs) {
        return runNow(scope, kind, data, reason, legs, null);
    }

    /** Blocking form of {@link #run} with a prepare step. */
    public Outcome runNow(String scope, String kind, String data, String reason, List<LedgerService.Leg> legs, Prepare prepare) {
        Handler handler = handlers.get(scope + ":" + kind);
        if (handler == null) {
            return new Outcome(false, "no handler for " + scope + ":" + kind, 0);
        }
        String key = scope + ":" + UUID.randomUUID().toString().replace("-", "").substring(0, 24);
        inflight.add(key);
        try {
            return runKeyed(handler, key, scope, kind, data, reason, legs, prepare);
        } finally {
            inflight.remove(key);
        }
    }

    private Outcome runKeyed(Handler handler, String key, String scope, String kind, String data, String reason, List<LedgerService.Leg> legs, Prepare prepare) {
        long id;
        try {
            id = db.transaction(c -> {
                if (prepare != null && !prepare.prepare(c)) {
                    return -1L;
                }
                try (var st = c.prepareStatement("INSERT INTO " + table + " (scope, jkey, kind, data, state, created_at) VALUES (?,?,?,?,'OPEN',?)",
                        java.sql.Statement.RETURN_GENERATED_KEYS)) {
                    st.setString(1, scope);
                    st.setString(2, key);
                    st.setString(3, kind);
                    st.setString(4, data == null ? "" : data);
                    st.setLong(5, System.currentTimeMillis());
                    st.executeUpdate();
                    try (var rs = st.getGeneratedKeys()) {
                        rs.next();
                        return rs.getLong(1);
                    }
                }
            });
        } catch (SQLException e) {
            log.log(Level.SEVERE, "Money journal: could not record the intent for " + scope + ":" + kind, e);
            return new Outcome(false, "storage error", 0);
        }
        if (id < 0) {
            return new Outcome(false, "refused", 0);
        }
        Entry entry = new Entry(id, scope, key, kind, data == null ? "" : data, System.currentTimeMillis());
        pause(DELAY_BEFORE);
        LedgerService.Result r = ledger.apply(key, reason, legs);
        if (!r.ok()) {
            finish(id, "FAILED", r.error());
            safeRollback(handler, entry);
            return new Outcome(false, r.error() == null ? "money move failed" : r.error(), id);
        }
        try {
            ledger.sync();
        } catch (RuntimeException e) {
            log.log(Level.SEVERE, "Money journal: could not make the move durable for " + key + "; recovery will settle it", e);
            return new Outcome(false, "storage error", id);
        }
        pause(DELAY_AFTER);
        return commit(handler, entry) ? new Outcome(true, null, id) : new Outcome(false, "storage error", id);
    }

    private boolean commit(Handler handler, Entry entry) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                db.transaction(c -> {
                    handler.commit(c, entry);
                    try (var st = c.prepareStatement("UPDATE " + table + " SET state = 'DONE', finished_at = ? WHERE id = ? AND state = 'OPEN'")) {
                        st.setLong(1, System.currentTimeMillis());
                        st.setLong(2, entry.id());
                        if (st.executeUpdate() != 1) {
                            throw new SQLException("intent " + entry.id() + " is not open");
                        }
                    }
                    return null;
                });
                return true;
            } catch (SQLException | RuntimeException e) {
                log.log(Level.SEVERE, "Money journal: commit of " + entry.key() + " failed (attempt " + (attempt + 1) + ")", e);
            }
        }
        return false;
    }

    private void finish(long id, String state, String note) {
        try {
            db.update("UPDATE " + table + " SET state = ?, finished_at = ?, note = ? WHERE id = ? AND state = 'OPEN'", state, System.currentTimeMillis(),
                    note == null ? "" : note.length() > 190 ? note.substring(0, 190) : note, id);
        } catch (SQLException e) {
            log.log(Level.WARNING, "Money journal: could not mark intent " + id + " " + state, e);
        }
    }

    private void safeRollback(Handler h, Entry e) {
        try {
            h.rollback(e);
        } catch (RuntimeException ex) {
            log.log(Level.WARNING, "Money journal: rollback handler failed for " + e.key(), ex);
        }
    }

    private boolean stillOpen(long id) {
        try {
            return db.selectOne("SELECT 1 FROM " + table + " WHERE id = ? AND state = 'OPEN'", rs -> 1, id).isPresent();
        } catch (SQLException e) {
            return false;
        }
    }

    /** The intents of {@code scope} that are still open. */
    public List<Entry> open(String scope) throws SQLException {
        return db.select("SELECT id, scope, jkey, kind, data, created_at FROM " + table + " WHERE scope = ? AND state = 'OPEN' ORDER BY id",
                rs -> new Entry(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getLong(6)), scope);
    }

    /** Finishes every open intent of the scope after a restart or crash. Returns how many were settled. Blocking. */
    public int recover(String scope) {
        List<Entry> open;
        try {
            open = open(scope);
        } catch (SQLException e) {
            log.log(Level.SEVERE, "Money journal: could not read open intents of " + scope, e);
            return 0;
        }
        int settled = 0;
        List<Entry> unknown = new ArrayList<>();
        for (Entry e : open) {
            if (inflight.contains(e.key()) || !stillOpen(e.id())) {
                continue;
            }
            Handler h = handlers.get(scope + ":" + e.kind());
            if (h == null) {
                unknown.add(e);
                continue;
            }
            Boolean applied = ledger.applied(e.key());
            if (applied == null) {
                unknown.add(e);
            } else if (applied) {
                if (commit(h, e)) {
                    settled++;
                    log.info("Money journal: completed " + e.kind() + " " + e.key() + " after a restart (the money had been moved).");
                }
            } else {
                finish(e.id(), "FAILED", "not stored before the restart");
                safeRollback(h, e);
                settled++;
                log.info("Money journal: cancelled " + e.kind() + " " + e.key() + " (the money move was not stored).");
            }
        }
        for (Entry e : unknown) {
            log.warning("Money journal: cannot tell whether " + e.kind() + " " + e.key() + " was applied; it stays open. Check /nexus journal.");
        }
        return settled;
    }

    /** Counts of intents by state for a scope (reconciliation and status commands). */
    public Map<String, Integer> counts(String scope) throws SQLException {
        Map<String, Integer> out = new ConcurrentHashMap<>();
        db.select("SELECT state, COUNT(*) FROM " + table + " WHERE scope = ? GROUP BY state", rs -> {
            out.put(rs.getString(1), rs.getInt(2));
            return null;
        }, scope);
        return out;
    }
}
