package dev.nexus.duels;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.ledger.LedgerService.Leg;
import dev.nexus.core.ledger.MoneyJournal;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.progress.CustomProgress;
import dev.nexus.core.util.StoredLocation;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.logging.Level;

/**
 * Challenges, matches, ratings and wagers. A wager leaves both accounts for the escrow account in one ledger move together with the match row,
 * and leaves escrow again in one move together with the settled match row, so a crash can neither lose nor duplicate it.
 */
public final class DuelService {

    public enum Result { OK, SELF, OFFLINE, BUSY_YOU, BUSY_THEM, NO_ARENA, WAGER_OFF, WAGER_RANGE, NO_FUNDS, NO_FUNDS_THEM, NOT_SAFE, TOO_SOON, PENDING, BEST_OF, NO_REQUEST, EXPIRED, FAILED }

    public static final String SCOPE = "duels";
    public static final UUID ESCROW = UUID.nameUUIDFromBytes("nexus-duels-escrow".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    /** An open challenge, valid until {@code expires}. */
    public record Challenge(UUID from, String fromName, UUID to, long wagerCents, int bestOf, long expires) {
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final DuelStore store;
    private final MessageBundle messages;
    private volatile LongSupplier clock;
    private volatile DuelSettings settings;
    private volatile boolean ready;
    private final Map<String, Arena> arenas = new ConcurrentHashMap<>();
    private final Map<String, Match> matches = new ConcurrentHashMap<>();
    private final Map<UUID, Match> byPlayer = new ConcurrentHashMap<>();
    private final Map<UUID, Match> watching = new ConcurrentHashMap<>();
    private final Map<UUID, Challenge> challenges = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastRequest = new ConcurrentHashMap<>();
    private final Map<String, Boolean> busyArenas = new ConcurrentHashMap<>();
    private final Map<UUID, Boolean> restoring = new ConcurrentHashMap<>();
    private long seq;
    private volatile java.util.function.Consumer<Player> untag = p -> {
    };

    public DuelService(Plugin plugin, NexusAPI nexus, DuelStore store, MessageBundle messages, DuelSettings settings, LongSupplier clock) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.messages = messages;
        this.settings = settings;
        this.clock = clock;
        nexus.journal().register(SCOPE, "stake", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) {
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                String[] p = e.data().split("\\|", -1);
                try {
                    nexus.database().transaction(c -> {
                        store.delete(c, p[0]);
                        return null;
                    });
                    store.dropReturn(UUID.fromString(p[1]));
                    store.dropReturn(UUID.fromString(p[2]));
                } catch (SQLException ex) {
                    plugin.getLogger().log(Level.SEVERE, "Could not drop the unfunded duel " + p[0], ex);
                }
            }
        });
        nexus.journal().register(SCOPE, "settle", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) {
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                plugin.getLogger().severe("The payout of duel " + e.data().split("\\|", -1)[0] + " could not be moved; the match stays settled and needs a look by staff.");
            }
        });
    }

    /** NexusCombat registers its way to drop a combat tag here, so duel hits never leave anyone tagged. */
    public void untagWith(java.util.function.Consumer<Player> untag) {
        this.untag = untag;
    }

    /** Replaces the time source; only tests need this. */
    void useClock(LongSupplier clock) {
        this.clock = clock;
    }

    public DuelStore store() {
        return store;
    }

    public DuelSettings settings() {
        return settings;
    }

    public void update(DuelSettings s) {
        this.settings = s;
    }

    // ---- start-up ----

    /** Settles what a crash left open: intents first, then matches that were running. Blocking, call before players can queue. */
    public int recover() {
        boolean provisioned = provisionEscrow();
        int n = nexus.journal().recover(SCOPE);
        ready = provisioned && nexus.economy().isAvailable();
        try {
            for (DuelStore.Open o : store.openMatches()) {
                if (matches.containsKey(o.id())) {
                    continue;
                }
                MoneyJournal.Outcome out;
                if (o.wagerCents() > 0) {
                    out = voidWithRefund(o.id(), o.first(), o.second(), o.wagerCents());
                } else {
                    out = nexus.database().transaction(c -> store.settle(c, o.id(), "VOID", null, 0, 0, "-", clock.getAsLong())) ? new MoneyJournal.Outcome(true, null, 0) : new MoneyJournal.Outcome(false, "refused", 0);
                }
                if (out.ok()) {
                    n++;
                } else {
                    plugin.getLogger().severe("Could not settle duel " + o.id() + " after the restart: " + out.error());
                }
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not read unfinished duels", e);
        }
        return n;
    }

    private MoneyJournal.Outcome voidWithRefund(String id, UUID first, UUID second, long cents) {
        List<Leg> legs = List.of(new Leg(ESCROW, -2 * cents / 100.0), new Leg(first, cents / 100.0), new Leg(second, cents / 100.0));
        return nexus.journal().runNow(SCOPE, "settle", id + "|void", "duel refund", legs, c -> store.settle(c, id, "VOID", null, 0, 0, "-", clock.getAsLong()));
    }

    /**
     * The escrow account has to start at zero. An economy may give a new account a starting balance, and a balance read of an account that does not
     * exist yet can show that starting balance, so the account is cleaned once and the fact is stored; reading the balance is not a reliable test.
     */
    private boolean provisionEscrow() {
        if (!nexus.economy().isAvailable()) {
            return false;
        }
        try {
            if (nexus.once().isClaimed(SCOPE, "escrow-provisioned")) {
                return true;
            }
            OfflinePlayer escrow = plugin.getServer().getOfflinePlayer(ESCROW);
            if (!nexus.ledger().apply(null, "duel escrow", List.of(new Leg(ESCROW, 0.01))).ok()) {
                return false;
            }
            nexus.ledger().sync();
            double now = nexus.economy().getBalance(escrow);
            if (now > 0 && !nexus.ledger().apply(null, "duel escrow", List.of(new Leg(ESCROW, -now))).ok()) {
                return false;
            }
            nexus.ledger().sync();
            nexus.once().claim(SCOPE, "escrow-provisioned", "duels");
            return true;
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not prepare the duel escrow account", e);
            return false;
        }
    }

    public boolean ready() {
        if (!ready && nexus.economy().isAvailable()) {
            ready = provisionEscrow(); // the economy plugin may finish loading after this one
        }
        return ready && nexus.journal().durable();
    }

    // ---- arenas ----

    public void loadArenas(ConfigFile file) {
        arenas.clear();
        var root = file.getSection("arenas");
        if (root == null) {
            return;
        }
        for (String id : root.getKeys(false)) {
            var s = root.getConfigurationSection(id);
            if (s == null) {
                continue;
            }
            arenas.put(id.toLowerCase(java.util.Locale.ROOT), new Arena(id.toLowerCase(java.util.Locale.ROOT), s.getString("name", id), spot(s.getString("first")), spot(s.getString("second")), spot(s.getString("spectate"))));
        }
    }

    private static StoredLocation spot(String s) {
        if (s == null) {
            return null;
        }
        String[] p = s.split(",");
        try {
            return new StoredLocation(p[0].trim(), Double.parseDouble(p[1]), Double.parseDouble(p[2]), Double.parseDouble(p[3]), p.length > 4 ? Float.parseFloat(p[4]) : 0f, p.length > 5 ? Float.parseFloat(p[5]) : 0f);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static String format(StoredLocation l) {
        return l.world() + "," + l.x() + "," + l.y() + "," + l.z() + "," + l.yaw() + "," + l.pitch();
    }

    public Collection<Arena> arenas() {
        return arenas.values();
    }

    public boolean arenaBusy(String id) {
        return busyArenas.containsKey(id);
    }

    public void putArena(Arena a) {
        arenas.put(a.id(), a);
    }

    public boolean removeArena(String id) {
        return !busyArenas.containsKey(id) && arenas.remove(id) != null;
    }

    private Arena freeArena() {
        List<Arena> free = new ArrayList<>();
        for (Arena a : arenas.values()) {
            if (a.complete() && !busyArenas.containsKey(a.id())) {
                free.add(a);
            }
        }
        return free.isEmpty() ? null : free.get((int) (Math.abs(clock.getAsLong() / 7) % free.size()));
    }

    // ---- state ----

    public Match matchOf(UUID player) {
        return byPlayer.get(player);
    }

    public Match watching(UUID player) {
        return watching.get(player);
    }

    public Collection<Match> running() {
        return List.copyOf(matches.values());
    }

    public boolean inDuel(UUID player) {
        return byPlayer.containsKey(player);
    }

    public boolean busy(UUID player) {
        return byPlayer.containsKey(player) || watching.containsKey(player) || restoring.containsKey(player);
    }

    public Challenge challengeFor(UUID target) {
        Challenge c = challenges.get(target);
        if (c != null && c.expires() < clock.getAsLong()) {
            challenges.remove(target, c);
            return null;
        }
        return c;
    }

    // ---- challenges ----

    public Result challenge(Player from, Player to, double wager, int bestOf) {
        if (from.getUniqueId().equals(to.getUniqueId())) {
            return Result.SELF;
        }
        DuelSettings s = settings;
        if (bestOf < 1 || bestOf > s.maxBestOf() || bestOf % 2 == 0) {
            return Result.BEST_OF;
        }
        if (busy(from.getUniqueId())) {
            return Result.BUSY_YOU;
        }
        if (busy(to.getUniqueId())) {
            return Result.BUSY_THEM;
        }
        if (freeArena() == null) {
            return Result.NO_ARENA;
        }
        long cents = Math.round(wager * 100);
        if (cents > 0) {
            if (!s.wagers() || !nexus.economy().isAvailable()) {
                return Result.WAGER_OFF;
            }
            if (cents < s.minWagerCents() || cents > s.maxWagerCents()) {
                return Result.WAGER_RANGE;
            }
            if (!ready()) {
                return Result.NOT_SAFE;
            }
            if (nexus.economy().getBalance(from) < cents / 100.0) {
                return Result.NO_FUNDS;
            }
        }
        long now = clock.getAsLong();
        Long last = lastRequest.get(from.getUniqueId());
        if (last != null && now - last < s.minRequestGapSeconds() * 1000L) {
            return Result.TOO_SOON;
        }
        Challenge old = challengeFor(to.getUniqueId());
        if (old != null && !old.from().equals(from.getUniqueId())) {
            return Result.PENDING;
        }
        lastRequest.put(from.getUniqueId(), now);
        challenges.put(to.getUniqueId(), new Challenge(from.getUniqueId(), from.getName(), to.getUniqueId(), cents, bestOf, now + s.requestSeconds() * 1000L));
        return Result.OK;
    }

    public boolean deny(Player target) {
        Challenge c = challenges.remove(target.getUniqueId());
        return c != null && c.expires() >= clock.getAsLong();
    }

    /** The target accepts. Completes when the match is stored and running (or refused). */
    public CompletableFuture<Result> accept(Player target) {
        Challenge c = challengeFor(target.getUniqueId());
        if (c == null) {
            return CompletableFuture.completedFuture(Result.NO_REQUEST);
        }
        Player from = plugin.getServer().getPlayer(c.from());
        if (from == null || !from.isOnline()) {
            challenges.remove(target.getUniqueId(), c);
            return CompletableFuture.completedFuture(Result.OFFLINE);
        }
        if (busy(from.getUniqueId())) {
            return CompletableFuture.completedFuture(Result.BUSY_THEM);
        }
        if (busy(target.getUniqueId())) {
            return CompletableFuture.completedFuture(Result.BUSY_YOU);
        }
        DuelSettings s = settings;
        if (c.wagerCents() > 0) {
            if (!ready()) {
                return CompletableFuture.completedFuture(Result.NOT_SAFE);
            }
            if (nexus.economy().getBalance(target) < c.wagerCents() / 100.0) {
                return CompletableFuture.completedFuture(Result.NO_FUNDS);
            }
            if (nexus.economy().getBalance(from) < c.wagerCents() / 100.0) {
                return CompletableFuture.completedFuture(Result.NO_FUNDS_THEM);
            }
        }
        Arena arena = freeArena();
        if (arena == null) {
            return CompletableFuture.completedFuture(Result.NO_ARENA);
        }
        if (challenges.remove(target.getUniqueId(), c) == false) {
            return CompletableFuture.completedFuture(Result.NO_REQUEST);
        }
        busyArenas.put(arena.id(), true);
        String id = newId();
        boolean sameAddress = s.requireDifferentAddress() && sameAddress(from, target);
        Match m = new Match(id, from.getUniqueId(), from.getName(), target.getUniqueId(), target.getName(), arena, c.wagerCents(), c.bestOf(), !sameAddress, clock.getAsLong());
        matches.put(id, m);
        byPlayer.put(from.getUniqueId(), m);
        byPlayer.put(target.getUniqueId(), m);
        StoredLocation fromPlace = StoredLocation.of(from.getLocation());
        StoredLocation targetPlace = StoredLocation.of(target.getLocation());
        DuelStore.Return r1 = new DuelStore.Return(from.getUniqueId(), fromPlace, from.getGameMode().name());
        DuelStore.Return r2 = new DuelStore.Return(target.getUniqueId(), targetPlace, target.getGameMode().name());
        CompletableFuture<Boolean> rankedCheck = !m.ranked() || s.pairCapPerDay() == 0 ? CompletableFuture.completedFuture(m.ranked())
                : store.rankedBetween(from.getUniqueId(), target.getUniqueId(), clock.getAsLong() - 86_400_000L).thenApply(n -> s.pairCapPerDay() == 0 || n < s.pairCapPerDay());
        return rankedCheck.thenCompose(ranked -> {
            Match fin = ranked == m.ranked() ? m : replaceRanked(m, ranked);
            long now = clock.getAsLong();
            CompletableFuture<Boolean> stored;
            if (fin.wagerCents() > 0) {
                List<Leg> legs = List.of(new Leg(from.getUniqueId(), -fin.wagerCents() / 100.0), new Leg(target.getUniqueId(), -fin.wagerCents() / 100.0), new Leg(ESCROW, 2 * fin.wagerCents() / 100.0));
                stored = nexus.journal().run(SCOPE, "stake", id + "|" + from.getUniqueId() + "|" + target.getUniqueId() + "|" + fin.wagerCents(), "duel stake", legs, conn -> {
                    store.insert(conn, id, fin.first(), fin.second(), arena.id(), fin.wagerCents(), fin.bestOf(), fin.ranked(), now);
                    store.saveReturn(conn, r1);
                    store.saveReturn(conn, r2);
                    return true;
                }).thenApply(MoneyJournal.Outcome::ok);
            } else {
                stored = nexus.database().transactionAsync(conn -> {
                    store.insert(conn, id, fin.first(), fin.second(), arena.id(), 0, fin.bestOf(), fin.ranked(), now);
                    store.saveReturn(conn, r1);
                    store.saveReturn(conn, r2);
                    return true;
                });
            }
            return stored.thenApply(ok -> {
                CompletableFuture<Result> out = new CompletableFuture<>();
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (!ok) {
                        forget(fin);
                        out.complete(Result.FAILED);
                        return;
                    }
                    Player a = plugin.getServer().getPlayer(fin.first());
                    Player b = plugin.getServer().getPlayer(fin.second());
                    if (a == null || b == null) {
                        // someone left while the money moved: settle as a draw so the stakes go back
                        matches.put(fin.id(), fin);
                        finish(fin, null, "left");
                        out.complete(Result.OFFLINE);
                        return;
                    }
                    beginRound(fin);
                    out.complete(Result.OK);
                });
                return out;
            }).thenCompose(f -> f).exceptionally(t -> {
                plugin.getLogger().log(Level.SEVERE, "Could not start duel " + id, t);
                plugin.getServer().getScheduler().runTask(plugin, () -> forget(m));
                return Result.FAILED;
            });
        }).exceptionally(t -> {
            plugin.getLogger().log(Level.SEVERE, "Could not start duel " + id, t);
            plugin.getServer().getScheduler().runTask(plugin, () -> forget(m));
            return Result.FAILED;
        });
    }

    private Match replaceRanked(Match m, boolean ranked) {
        Match n = new Match(m.id(), m.first(), m.firstName(), m.second(), m.secondName(), m.arena(), m.wagerCents(), m.bestOf(), ranked, m.startedAt());
        matches.put(n.id(), n);
        byPlayer.put(n.first(), n);
        byPlayer.put(n.second(), n);
        return n;
    }

    private void forget(Match m) {
        matches.remove(m.id());
        byPlayer.remove(m.first(), byPlayer.get(m.first()));
        byPlayer.remove(m.second(), byPlayer.get(m.second()));
        busyArenas.remove(m.arena().id());
    }

    private static boolean sameAddress(Player a, Player b) {
        var x = a.getAddress();
        var y = b.getAddress();
        return x != null && y != null && x.getAddress() != null && x.getAddress().equals(y.getAddress());
    }

    private String newId() {
        long t = clock.getAsLong();
        return Long.toString(t, 36) + Long.toString(++seq, 36) + Integer.toString((int) (Math.random() * 1_000_000), 36);
    }

    // ---- rounds ----

    private void beginRound(Match m) {
        Player a = plugin.getServer().getPlayer(m.first());
        Player b = plugin.getServer().getPlayer(m.second());
        if (a == null || b == null) {
            finish(m, a == null ? (b == null ? null : m.second()) : m.first(), "left");
            return;
        }
        m.phase(Match.Phase.COUNTDOWN);
        m.countdown(settings.countdownSeconds());
        for (Player p : List.of(a, b)) {
            p.setGameMode(GameMode.SURVIVAL);
            heal(p);
            untag.accept(p);
        }
        a.teleport(m.arena().first().toLocation());
        b.teleport(m.arena().second().toLocation());
        Placeholders ph = Placeholders.of("a", m.firstName(), "b", m.secondName(), "wager", money(m.wagerCents())).add("best", m.bestOf());
        messages.send(a, "match.start", ph);
        messages.send(b, "match.start", ph);
        if (settings.countdownSeconds() == 0) {
            m.phase(Match.Phase.FIGHTING);
        }
    }

    private void heal(Player p) {
        var max = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(max == null ? 20 : max.getValue());
        p.setFoodLevel(20);
        p.setSaturation(20f);
        p.setFireTicks(0);
        p.setFallDistance(0);
        if (settings.healBetweenRounds()) {
            for (PotionEffect e : new ArrayList<>(p.getActivePotionEffects())) {
                p.removePotionEffect(e.getType());
            }
        }
    }

    /** Called once a second. */
    public void tick() {
        long now = clock.getAsLong();
        challenges.values().removeIf(c -> c.expires() < now);
        for (Match m : List.copyOf(matches.values())) {
            switch (m.phase()) {
                case COUNTDOWN -> {
                    Player a = plugin.getServer().getPlayer(m.first());
                    Player b = plugin.getServer().getPlayer(m.second());
                    if (m.countdown() <= 0) {
                        m.phase(Match.Phase.FIGHTING);
                        for (Player p : new Player[]{a, b}) {
                            if (p != null) {
                                messages.send(p, "match.go");
                                nexus.sounds().play(p, "success");
                            }
                        }
                    } else {
                        for (Player p : new Player[]{a, b}) {
                            if (p != null) {
                                messages.send(p, "match.countdown", Placeholders.of("seconds", m.countdown()));
                            }
                        }
                        m.countdown(m.countdown() - 1);
                    }
                }
                case FIGHTING -> {
                    if (now - m.startedAt() > settings.timeLimitSeconds() * 1000L) {
                        finish(m, null, "time");
                    }
                }
                default -> {
                }
            }
        }
    }

    /** A duelist took a hit that would kill. Returns true when the hit must be cancelled (the round is over). */
    public boolean lethal(Player victim) {
        Match m = byPlayer.get(victim.getUniqueId());
        if (m == null || m.phase() != Match.Phase.FIGHTING) {
            return false;
        }
        UUID winner = m.other(victim.getUniqueId());
        m.addWin(winner);
        Player w = plugin.getServer().getPlayer(winner);
        Placeholders ph = Placeholders.of("winner", m.nameOf(winner), "loser", m.nameOf(victim.getUniqueId()), "a", m.wins(m.first())).add("b", m.wins(m.second()));
        if (m.wins(winner) >= m.target()) {
            finish(m, winner, "score");
        } else {
            m.phase(Match.Phase.COUNTDOWN);
            messages.send(victim, "match.round-lost", ph);
            if (w != null) {
                messages.send(w, "match.round-won", ph);
            }
            beginRound(m);
        }
        return true;
    }

    /** A duelist logged out or was removed: the other one takes the match. */
    public void forfeit(UUID quitter) {
        Match m = byPlayer.get(quitter);
        if (m != null && m.phase() != Match.Phase.PREPARING) {
            finish(m, m.other(quitter), "forfeit");
        }
    }

    /** Ends a match with a winner, or as a draw (null). Always safe to call twice. */
    public void finish(Match m, UUID winner, String why) {
        finish(m, winner, why, false);
    }

    private void finish(Match m, UUID winner, String why, boolean sync) {
        if (m.phase() == Match.Phase.ENDED) {
            return;
        }
        m.phase(Match.Phase.ENDED);
        forget(m);
        UUID loser = winner == null ? null : m.other(winner);
        int[] delta = new int[2];
        String score = m.wins(m.first()) + "-" + m.wins(m.second());
        long now = clock.getAsLong();
        DuelSettings s = settings;
        boolean ranked = m.ranked() && winner != null;
        MoneyJournal.Prepare prepare = conn -> {
            if (ranked) {
                DuelStore.Rating w = store.rating(conn, winner, s.startRating());
                DuelStore.Rating l = store.rating(conn, loser, s.startRating());
                int d = Elo.delta(w.rating(), l.rating(), s.kFactor());
                int lose = Math.min(d, l.rating());
                store.saveRating(conn, new DuelStore.Rating(winner, m.nameOf(winner), w.rating() + d, w.wins() + 1, w.losses(), w.streak() + 1, Math.max(w.bestStreak(), w.streak() + 1)));
                store.saveRating(conn, new DuelStore.Rating(loser, m.nameOf(loser), l.rating() - lose, l.wins(), l.losses() + 1, 0, l.bestStreak()));
                delta[0] = winner.equals(m.first()) ? d : -lose;
                delta[1] = winner.equals(m.first()) ? -lose : d;
            }
            return store.settle(conn, m.id(), winner == null ? "VOID" : "DONE", winner, delta[0], delta[1], score, now);
        };
        restoreAll(m, sync);
        CompletableFuture<Boolean> done;
        long tax = 0;
        if (m.wagerCents() > 0) {
            long gross = 2 * m.wagerCents();
            List<Leg> legs;
            String reason;
            if (winner == null) {
                legs = List.of(new Leg(ESCROW, -gross / 100.0), new Leg(m.first(), m.wagerCents() / 100.0), new Leg(m.second(), m.wagerCents() / 100.0));
                reason = "duel refund";
            } else {
                tax = Math.round(gross * s.taxPercent() / 100.0);
                legs = tax == 0 ? List.of(new Leg(ESCROW, -gross / 100.0), new Leg(winner, gross / 100.0))
                        : List.of(new Leg(ESCROW, -gross / 100.0), new Leg(winner, (gross - tax) / 100.0));
                reason = "duel payout";
            }
            String data = m.id() + "|" + (winner == null ? "void" : winner.toString());
            done = sync ? CompletableFuture.completedFuture(nexus.journal().runNow(SCOPE, "settle", data, reason, legs, prepare).ok())
                    : nexus.journal().run(SCOPE, "settle", data, reason, legs, prepare).thenApply(MoneyJournal.Outcome::ok);
        } else if (sync) {
            boolean ok;
            try {
                ok = nexus.database().transaction(conn -> prepare.prepare(conn));
            } catch (SQLException e) {
                plugin.getLogger().log(Level.SEVERE, "Could not settle duel " + m.id(), e);
                ok = false;
            }
            done = CompletableFuture.completedFuture(ok);
        } else {
            done = nexus.database().transactionAsync(conn -> prepare.prepare(conn));
        }
        long fTax = tax;
        java.util.function.Consumer<Runnable> onMain = sync ? Runnable::run : r -> plugin.getServer().getScheduler().runTask(plugin, r);
        done.whenComplete((ok, t) -> onMain.accept(() -> {
            if (t != null || !Boolean.TRUE.equals(ok)) {
                plugin.getLogger().log(Level.SEVERE, "Duel " + m.id() + " could not be settled" + (t == null ? "" : ": " + t.getMessage()), t);
                return;
            }
            announce(m, winner, why, delta, fTax);
            plugin.getServer().getPluginManager().callEvent(new DuelFinishedEvent(m.id(), winner, loser, m.wagerCents(), ranked));
            if (winner != null) {
                Player w = plugin.getServer().getPlayer(winner);
                if (w != null) {
                    CustomProgress.fire(w, "duels.win", 1, w.getLocation());
                }
            }
        }));
    }

    private void announce(Match m, UUID winner, String why, int[] delta, long tax) {
        Player a = plugin.getServer().getPlayer(m.first());
        Player b = plugin.getServer().getPlayer(m.second());
        String score = m.wins(m.first()) + "-" + m.wins(m.second());
        for (Player p : new Player[]{a, b}) {
            if (p == null) {
                continue;
            }
            int mine = p.getUniqueId().equals(m.first()) ? delta[0] : delta[1];
            Placeholders ph = Placeholders.of("winner", winner == null ? "-" : m.nameOf(winner), "score", score, "rating", (mine >= 0 ? "+" : "") + mine)
                    .add("won", money(2 * m.wagerCents() - tax)).add("wager", money(m.wagerCents()));
            String key = winner == null ? "match.draw" : winner.equals(p.getUniqueId()) ? "match.won" : "match.lost";
            messages.send(p, key, ph);
            if (m.wagerCents() > 0) {
                messages.send(p, winner == null ? "match.refund" : winner.equals(p.getUniqueId()) ? "match.paid" : "match.stake-lost", ph);
            }
            nexus.sounds().play(p, winner != null && winner.equals(p.getUniqueId()) ? "success" : "error");
        }
    }

    private String money(long cents) {
        return nexus.economy().format(cents / 100.0);
    }

    // ---- put people back ----

    private void restoreAll(Match m, boolean sync) {
        for (UUID id : List.of(m.first(), m.second())) {
            Player p = plugin.getServer().getPlayer(id);
            if (p != null && p.isOnline()) {
                if (sync) {
                    restoreNow(p);
                } else {
                    restore(p);
                }
            }
        }
        for (UUID id : List.copyOf(m.spectators())) {
            watching.remove(id);
            Player p = plugin.getServer().getPlayer(id);
            if (p != null && p.isOnline()) {
                if (sync) {
                    restoreNow(p);
                } else {
                    restore(p);
                }
            }
        }
        m.spectators().clear();
    }

    private void restoreNow(Player p) {
        try {
            var r = store.returnOfNow(p.getUniqueId());
            if (r.isPresent()) {
                if (r.get().where().isWorldLoaded()) {
                    p.teleport(r.get().where().toLocation());
                }
                try {
                    p.setGameMode(GameMode.valueOf(r.get().gameMode()));
                } catch (IllegalArgumentException e) {
                    p.setGameMode(GameMode.SURVIVAL);
                }
                heal(p);
                nexus.database().update("DELETE FROM " + nexus.database().table("duels_return") + " WHERE player = ?", p.getUniqueId().toString());
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not put " + p.getName() + " back at shutdown", e);
        }
    }

    /** Sends a player to where they stood before, from the stored return point. Also used on join after a crash. */
    public CompletableFuture<Boolean> restore(Player p) {
        UUID id = p.getUniqueId();
        restoring.put(id, true);
        return store.returnOf(id).thenApply(r -> {
            CompletableFuture<Boolean> out = new CompletableFuture<>();
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                try {
                    if (r.isEmpty() || !p.isOnline() || byPlayer.containsKey(id) || watching.containsKey(id)) {
                        out.complete(false);
                        return;
                    }
                    DuelStore.Return back = r.get();
                    if (back.where().isWorldLoaded()) {
                        p.teleport(back.where().toLocation());
                    }
                    try {
                        p.setGameMode(GameMode.valueOf(back.gameMode()));
                    } catch (IllegalArgumentException e) {
                        p.setGameMode(GameMode.SURVIVAL);
                    }
                    heal(p);
                    store.dropReturn(id);
                    out.complete(true);
                } finally {
                    restoring.remove(id);
                }
            });
            return out;
        }).thenCompose(f -> f).whenComplete((v, t) -> restoring.remove(id));
    }

    // ---- spectating ----

    public Result spectate(Player p, Player target) {
        Match m = byPlayer.get(target.getUniqueId());
        if (m == null || m.phase() == Match.Phase.PREPARING || m.phase() == Match.Phase.ENDED) {
            return Result.NO_REQUEST;
        }
        if (busy(p.getUniqueId())) {
            return Result.BUSY_YOU;
        }
        watching.put(p.getUniqueId(), m);
        m.spectators().add(p.getUniqueId());
        store.saveReturnAsync(new DuelStore.Return(p.getUniqueId(), StoredLocation.of(p.getLocation()), p.getGameMode().name())).whenComplete((v, t) ->
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    if (watching.get(p.getUniqueId()) == m && p.isOnline()) {
                        p.setGameMode(GameMode.SPECTATOR);
                        p.teleport(m.arena().spectate().toLocation());
                    }
                }));
        return Result.OK;
    }

    public boolean stopWatching(Player p) {
        Match m = watching.remove(p.getUniqueId());
        if (m == null) {
            return false;
        }
        m.spectators().remove(p.getUniqueId());
        p.setGameMode(GameMode.SURVIVAL);
        restore(p);
        return true;
    }

    /** A spectator disconnected; their return point stays stored and is used at the next join. */
    public void spectatorQuit(UUID id) {
        Match m = watching.remove(id);
        if (m != null) {
            m.spectators().remove(id);
        }
    }

    public void clearTransient(UUID id) {
        challenges.remove(id);
        challenges.values().removeIf(c -> c.from().equals(id));
        lastRequest.remove(id);
    }

    /** Ends everything for a shutdown: running matches are drawn so stakes go back. */
    public void shutdown() {
        for (Match m : List.copyOf(matches.values())) {
            if (m.phase() != Match.Phase.PREPARING) {
                finish(m, null, "shutdown", true);
            }
        }
    }

    public void messageBlocked(Player p) {
        messages.send(p, "match.command-blocked");
    }

    public void messageRestored(Player p) {
        messages.send(p, "match.restored");
    }

    public Map<String, Object> snapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("matches", matches.size());
        out.put("arenas", arenas.size());
        return out;
    }
}
