package dev.nexus.votes;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.reward.RewardBundle;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;
import java.util.logging.Level;

/**
 * Takes votes in, pays them out once. A vote waits in the queue (shared by every server on the same database) until its player is online
 * anywhere; the server where they are claims it with one guarded UPDATE, so two servers cannot both pay it. The queue row is marked paid in
 * the same transaction that counts it, before the reward is handed out: a crash in between loses a reward at worst, it never doubles one.
 */
public final class VoteService {

    public enum Ingest { QUEUED, DUPLICATE, INVALID, TOO_OLD, FUTURE }

    /** What one paid vote did. */
    public record Delivery(Vote vote, VoteStore.Stats stats, int streak, boolean streakMilestone, List<Integer> goals, boolean blocked) {
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final VoteStore store;
    private final ConfigFile config;
    private final MessageBundle messages;
    private final LongSupplier clock;
    private volatile VoteSettings settings;
    private final Map<UUID, VoteStore.Stats> cache = new ConcurrentHashMap<>();
    private final Map<UUID, Integer> streaks = new ConcurrentHashMap<>();
    private final Map<UUID, Object> delivering = new ConcurrentHashMap<>();

    public VoteService(Plugin plugin, NexusAPI nexus, VoteStore store, ConfigFile config, MessageBundle messages, VoteSettings settings, LongSupplier clock) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.config = config;
        this.messages = messages;
        this.settings = settings;
        this.clock = clock;
    }

    public VoteStore store() {
        return store;
    }

    public VoteSettings settings() {
        return settings;
    }

    public void update(VoteSettings s) {
        this.settings = s;
    }

    public long now() {
        return clock.getAsLong();
    }

    // ---- ingest ----

    public CompletableFuture<Ingest> ingest(Vote v) {
        if (!Vote.validName(v.username()) || v.service().isBlank() || v.service().length() > 64) {
            return CompletableFuture.completedFuture(Ingest.INVALID);
        }
        long now = now();
        if (v.votedAt() > now + 5 * 60_000L) {
            return CompletableFuture.completedFuture(Ingest.FUTURE);
        }
        if (v.votedAt() < now - settings.maxAgeDays() * 86_400_000L) {
            return CompletableFuture.completedFuture(Ingest.TOO_OLD);
        }
        return store.enqueue(v, now).thenApply(fresh -> {
            if (fresh) {
                plugin.getServer().getScheduler().runTask(plugin, () -> {
                    Player p = plugin.getServer().getPlayerExact(v.username());
                    if (p != null) {
                        deliver(p);
                    }
                });
            }
            return fresh ? Ingest.QUEUED : Ingest.DUPLICATE;
        });
    }

    // ---- delivery ----

    /** Pays every waiting vote of the player. Safe to call at any time; overlapping calls for one player are folded into one. */
    public CompletableFuture<List<Delivery>> deliver(Player p) {
        if (delivering.putIfAbsent(p.getUniqueId(), Boolean.TRUE) != null) {
            return CompletableFuture.completedFuture(List.of());
        }
        VoteSettings s = settings;
        return store.db().transactionAsync(c -> {
            List<Delivery> out = new ArrayList<>();
            for (VoteStore.Queued q : store.pending(c, p.getName())) {
                long now = now();
                Vote vote = new Vote(q.id(), p.getName(), q.service(), q.address(), q.votedAt());
                if (s.addressLimit() > 0 && !q.address().isBlank() && store.paidFromAddress(c, q.address(), now - 86_400_000L) >= s.addressLimit()) {
                    if (store.settle(c, q.id(), "BLOCKED", p.getUniqueId(), now)) {
                        out.add(new Delivery(vote, null, 0, false, List.of(), true));
                    }
                    continue;
                }
                if (!store.settle(c, q.id(), "PAID", p.getUniqueId(), now)) {
                    continue; // another server was faster
                }
                String month = month(q.votedAt(), s.zone());
                VoteStore.Stats stats = store.bump(c, p.getUniqueId(), p.getName(), month, q.votedAt());
                int streak = streak(c, p.getUniqueId(), q.votedAt(), s.zone());
                boolean milestone = s.streakMilestones().contains(streak);
                VoteStore.Stats server = store.bump(c, VoteStore.SERVER, "server", month, q.votedAt());
                List<Integer> reached = new ArrayList<>();
                for (int goal : s.goals()) {
                    if (server.monthCount() >= goal && store.reach(c, month, goal, now)) {
                        reached.add(goal);
                    }
                }
                out.add(new Delivery(vote, stats, streak, milestone, reached, false));
            }
            return out;
        }).whenComplete((r, t) -> delivering.remove(p.getUniqueId())).thenApply(list -> {
            plugin.getServer().getScheduler().runTask(plugin, () -> payOut(p, list));
            return list;
        }).exceptionally(t -> {
            plugin.getLogger().log(Level.SEVERE, "Could not pay the votes of " + p.getName(), t);
            return List.of();
        });
    }

    private int streak(java.sql.Connection c, UUID owner, long votedAt, ZoneId zone) throws java.sql.SQLException {
        long day = day(votedAt, zone);
        VoteStore.Streak old = store.streak(c, owner);
        if (old == null) {
            store.putStreak(c, owner, new VoteStore.Streak(1, 1, day), false);
            return 1;
        }
        int cur = old.current();
        if (day == old.lastDay() || day < old.lastDay()) {
            return cur; // same day, or a late vote of an earlier day: the streak does not move
        }
        cur = day == old.lastDay() + 1 ? cur + 1 : 1;
        store.putStreak(c, owner, new VoteStore.Streak(cur, Math.max(cur, old.best()), day), true);
        return cur;
    }

    /** The month key (yyyy-MM) of now in the configured zone. */
    public String currentMonth() {
        return month(now(), settings.zone());
    }

    static long day(long millis, ZoneId zone) {
        return Instant.ofEpochMilli(millis).atZone(zone).toLocalDate().toEpochDay();
    }

    static String month(long millis, ZoneId zone) {
        LocalDate d = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate();
        return String.format("%04d-%02d", d.getYear(), d.getMonthValue());
    }

    private void payOut(Player p, List<Delivery> list) {
        for (Delivery d : list) {
            if (d.blocked()) {
                messages.send(p, "info.blocked", Placeholders.of("service", d.vote().service()));
                continue;
            }
            cache.put(p.getUniqueId(), d.stats());
            streaks.put(p.getUniqueId(), d.streak());
            if (!p.isOnline()) {
                continue;
            }
            Placeholders ph = Placeholders.of("service", d.vote().service(), "streak", d.streak(), "total", d.stats().total()).add("month", d.stats().monthCount());
            give(p, "rewards.vote", ph);
            messages.send(p, "info.paid", ph);
            if (d.streakMilestone()) {
                give(p, "streak-rewards." + d.streak(), ph);
                messages.send(p, "info.streak-milestone", ph);
            }
            if (settings.announce() && messages.exists("info.announce")) {
                messages.broadcast("info.announce", Placeholders.of("player", p.getName(), "service", d.vote().service()));
            }
            nexus.sounds().play(p, "success");
        }
        // a goal belongs to the server: it runs even when the voter left in the meantime
        for (Delivery d : list) {
            if (!d.blocked()) {
                for (int goal : d.goals()) {
                    runGoal(goal, d.stats().monthKey());
                }
            }
        }
        if (!list.isEmpty() && p.isOnline()) {
            store.queuedFor(p.getName()).thenAccept(n -> {
                if (n > 0) {
                    plugin.getServer().getScheduler().runTask(plugin, () -> deliver(p));
                }
            });
        }
    }

    private void runGoal(int goal, String month) {
        var section = config.getSection("goals." + goal);
        if (section == null) {
            return;
        }
        Placeholders ph = Placeholders.of("goal", goal, "month", month);
        for (String line : section.getStringList("broadcast")) {
            plugin.getServer().broadcast(dev.nexus.core.message.TextFormatter.parse(ph.applyBraces(line), ph.toResolvers()));
        }
        for (String cmd : section.getStringList("commands")) {
            plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(), ph.applyBraces(cmd.startsWith("/") ? cmd.substring(1) : cmd));
        }
        var online = plugin.getServer().getOnlinePlayers();
        RewardBundle each = RewardBundle.parse(section.getConfigurationSection("online-players"), plugin.getLogger());
        if (!each.isEmpty()) {
            for (Player p : online) {
                each.give(nexus, p, RewardBundle.Overflow.DROP, ph);
            }
        }
    }

    private void give(Player p, String path, Placeholders ph) {
        RewardBundle bundle = RewardBundle.parse(config.getSection(path), plugin.getLogger());
        if (!bundle.isEmpty()) {
            bundle.give(nexus, p, RewardBundle.Overflow.DROP, ph);
        }
    }

    // ---- cache for placeholders and menus ----

    public void load(Player p) {
        store.stats(p.getUniqueId()).thenAccept(o -> o.ifPresent(s -> cache.put(p.getUniqueId(), s)));
        store.streak(p.getUniqueId()).thenAccept(o -> o.ifPresent(s -> streaks.put(p.getUniqueId(), isAlive(s) ? s.current() : 0)));
    }

    private boolean isAlive(VoteStore.Streak s) {
        long today = day(now(), settings.zone());
        return s.lastDay() >= today - 1;
    }

    public void unload(UUID id) {
        cache.remove(id);
        streaks.remove(id);
        delivering.remove(id);
    }

    public int total(UUID id) {
        VoteStore.Stats s = cache.get(id);
        return s == null ? 0 : s.total();
    }

    public int monthly(UUID id) {
        VoteStore.Stats s = cache.get(id);
        return s == null || !s.monthKey().equals(currentMonth()) ? 0 : s.monthCount();
    }

    /** True when the player's last counted vote was today (server's vote time zone). */
    public boolean votedToday(UUID id) {
        VoteStore.Stats s = cache.get(id);
        return s != null && s.lastVote() > 0 && day(s.lastVote(), settings.zone()) == day(now(), settings.zone());
    }

    public int streak(UUID id) {
        return streaks.getOrDefault(id, 0);
    }
}
