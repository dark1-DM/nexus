package dev.nexus.events;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.ledger.LedgerService.Leg;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.core.progress.ProgressType;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/** Runs competitions: starts them on schedule, counts progress events, ends them once and pays the prizes once. */
public final class EventService {

    /** A competition that is running now. Scores live in memory and are saved every few seconds and at the end. */
    public static final class Live {
        public final EventDef def;
        public final long runId;
        public final long endsAt;
        final Map<UUID, Long> scores = new ConcurrentHashMap<>();
        final Map<UUID, String> names = new ConcurrentHashMap<>();
        final Map<UUID, long[]> rate = new ConcurrentHashMap<>();
        final Set<UUID> dirty = ConcurrentHashMap.newKeySet();
        /** "killer:victim" pairs already counted. Kept in memory only, so a restart forgets them. */
        final Set<String> victims = ConcurrentHashMap.newKeySet();
        /** Set when there is nothing left to do (treasure found, boss dead); the next tick ends the run. */
        volatile boolean done;

        Live(EventDef def, long runId, long endsAt) {
            this.def = def;
            this.runId = runId;
            this.endsAt = endsAt;
        }

        public long scoreOf(UUID id) {
            return scores.getOrDefault(id, 0L);
        }

        public int participants() {
            return scores.size();
        }

        /** Everybody's score together (the progress of a community goal). */
        public long total() {
            long sum = 0;
            for (long s : scores.values()) {
                sum += s;
            }
            return sum;
        }
    }

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final EventStore store;
    private volatile List<EventDef> defs;
    private final Map<String, Live> live = new ConcurrentHashMap<>();
    private final Set<String> warned = ConcurrentHashMap.newKeySet();
    private long lastRetry;
    private java.util.function.Predicate<EventDef> available = d -> true;

    public EventService(Plugin plugin, NexusAPI nexus, EventStore store, List<EventDef> defs) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.defs = defs;
    }

    void availability(java.util.function.Predicate<EventDef> available) {
        this.available = available;
    }

    /** Points from something this plugin watches itself (world events). */
    public void addScore(Live l, Player p, long amount) {
        if (amount > 0) {
            l.scores.merge(p.getUniqueId(), amount, Long::sum);
            l.names.put(p.getUniqueId(), p.getName());
            l.dirty.add(p.getUniqueId());
        }
    }

    public EventStore store() {
        return store;
    }

    public List<EventDef> defs() {
        return defs;
    }

    public void update(List<EventDef> defs) {
        this.defs = defs;
    }

    public EventDef def(String id) {
        for (EventDef d : defs) {
            if (d.id().equals(id.toLowerCase(Locale.ROOT))) {
                return d;
            }
        }
        return null;
    }

    public Live running(String id) {
        return live.get(id.toLowerCase(Locale.ROOT));
    }

    public List<Live> running() {
        return new ArrayList<>(live.values());
    }

    // ---- start-up ----

    /** Picks up runs that were active when the server stopped; ones that ended meanwhile are finished now. Blocking. */
    public void restore(long now) {
        try {
            for (EventStore.Run r : store.active()) {
                EventDef d = def(r.event());
                if (d == null) {
                    store.end(r.id());
                    continue;
                }
                Live l = new Live(d, r.id(), r.endsAt());
                for (EventStore.Score s : store.top(r.id(), 100_000)) {
                    l.scores.put(s.player(), s.score());
                    l.names.put(s.player(), s.name());
                }
                live.putIfAbsent(d.id(), l);
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not restore running events", e);
        }
        tick(now);
    }

    // ---- scheduling ----

    public synchronized void tick(long now) {
        for (Live l : new ArrayList<>(live.values())) {
            if (now >= l.endsAt || l.done || l.def.community() && l.total() >= l.def.target()) {
                finish(l);
            }
        }
        if (now - lastRetry >= 60_000L) {
            lastRetry = now;
            payOwed();
        }
        for (EventDef d : defs) {
            if (live.containsKey(d.id()) || !available.test(d)) {
                continue;
            }
            if (!d.days().isEmpty() && !d.days().contains(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).getDayOfWeek())) {
                continue;
            }
            try {
                long last = store.lastStart(d.id()).orElse(0L);
                boolean due = false;
                if (d.everyMinutes() > 0 && now - last >= d.everyMinutes() * 60_000L) {
                    due = true;
                }
                ZoneId zone = ZoneId.systemDefault();
                LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
                for (var t : d.dailyAt()) {
                    long at = today.atTime(t).atZone(zone).toInstant().toEpochMilli();
                    if (now >= at && last < at && now < at + 5 * 60_000L) {
                        due = true;
                    }
                }
                if (due) {
                    start(d, now);
                }
            } catch (SQLException e) {
                plugin.getLogger().log(Level.WARNING, "Event schedule check failed for " + d.id(), e);
            }
        }
    }

    public synchronized Live start(EventDef d, long now) throws SQLException {
        if (live.containsKey(d.id())) {
            return null;
        }
        long ends = now + d.durationMinutes() * 60_000L;
        Live l = new Live(d, store.start(d.id(), now, ends), ends);
        live.put(d.id(), l);
        plugin.getServer().getScheduler().runTask(plugin, () -> plugin.getServer().getPluginManager().callEvent(new EventStartedEvent(d.id(), d.name())));
        return l;
    }

    /** Ends a running event now (admin). Returns false when it was not running. */
    public synchronized boolean stop(String id) {
        Live l = live.get(id.toLowerCase(Locale.ROOT));
        if (l == null) {
            return false;
        }
        finish(l);
        return true;
    }

    // ---- counting ----

    /** Counts one progress event for every running competition it belongs to. Cheap and safe from any thread. */
    public void onProgress(NexusProgressEvent e) {
        Player p = e.player();
        if (p == null || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR || e.amount() <= 0) {
            return;
        }
        if (e.playerPlaced()) {
            return;
        }
        long now = System.currentTimeMillis();
        for (Live l : live.values()) {
            EventDef d = l.def;
            if (d.arena() != null || d.type() != e.type() || now >= l.endsAt) {
                continue;
            }
            if (!d.keys().isEmpty() && !d.keys().contains(String.valueOf(e.key()).toUpperCase(Locale.ROOT))) {
                continue;
            }
            if (d.type() == ProgressType.PLAYER_KILL && d.uniqueVictims() && e.source() instanceof PlayerDeathEvent death
                    && !l.victims.add(p.getUniqueId() + ":" + death.getEntity().getUniqueId())) {
                continue;
            }
            long[] bucket = l.rate.computeIfAbsent(p.getUniqueId(), k -> new long[2]);
            long minute = now / 60_000L;
            int add;
            synchronized (bucket) {
                if (bucket[0] != minute) {
                    bucket[0] = minute;
                    bucket[1] = 0;
                }
                add = (int) Math.max(0, Math.min(e.amount(), d.maxScorePerMinute() - bucket[1]));
                bucket[1] += add;
            }
            if (add > 0) {
                l.scores.merge(p.getUniqueId(), (long) add, Long::sum);
                l.names.put(p.getUniqueId(), p.getName());
                l.dirty.add(p.getUniqueId());
            }
        }
    }

    public void flush() {
        for (Live l : live.values()) {
            flush(l);
        }
    }

    private void flush(Live l) {
        for (UUID id : new ArrayList<>(l.dirty)) {
            l.dirty.remove(id);
            try {
                store.set(l.runId, id, l.names.getOrDefault(id, "?"), l.scoreOf(id));
            } catch (SQLException e) {
                l.dirty.add(id);
                plugin.getLogger().log(Level.WARNING, "Could not save an event score", e);
            }
        }
    }

    public List<EventStore.Score> standings(Live l, int limit) {
        List<EventStore.Score> out = new ArrayList<>();
        l.scores.forEach((id, s) -> out.add(new EventStore.Score(id, l.names.getOrDefault(id, "?"), s)));
        out.sort((a, b) -> a.score() != b.score() ? Long.compare(b.score(), a.score()) : a.name().compareToIgnoreCase(b.name()));
        return out.size() > limit ? new ArrayList<>(out.subList(0, limit)) : out;
    }

    // ---- ending and prizes ----

    private void finish(Live l) {
        live.remove(l.def.id());
        flush(l);
        List<EventStore.Score> ranking = standings(l, Integer.MAX_VALUE);
        Boolean reached = l.def.community() ? l.total() >= l.def.target() : null;
        try {
            if (!store.end(l.runId, Boolean.FALSE.equals(reached) ? List.of() : owed(l, ranking))) {
                return; // another server or an earlier call ended it
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.SEVERE, "Could not end event run " + l.runId, e);
            live.put(l.def.id(), l);
            return;
        }
        payOwed();
        List<EventStore.Score> top = ranking.size() > 1000 ? new ArrayList<>(ranking.subList(0, 1000)) : ranking;
        plugin.getServer().getScheduler().runTask(plugin, () -> plugin.getServer().getPluginManager().callEvent(new EventEndedEvent(l.def.id(), l.def.name(), top, reached)));
    }

    /** Rank prizes, then the participation reward for everyone else who reached the minimum score. */
    private List<EventStore.Owed> owed(Live l, List<EventStore.Score> ranking) {
        List<EventStore.Owed> out = new ArrayList<>();
        Set<UUID> ranked = new HashSet<>();
        for (EventDef.Prize prize : l.def.prizes()) {
            if (prize.position() < 1 || prize.position() > ranking.size()) {
                continue;
            }
            EventStore.Score s = ranking.get(prize.position() - 1);
            if (s.score() >= l.def.minScore() && ranked.add(s.player())) {
                out.add(new EventStore.Owed(l.runId, l.def.id(), prize.position(), s.player(), s.name(), prize.moneyCents(), prize.commands()));
            }
        }
        EventDef.Prize part = l.def.participation();
        if (part != null) {
            for (EventStore.Score s : ranking) {
                if (s.score() >= l.def.minScore() && !ranked.contains(s.player())) {
                    out.add(new EventStore.Owed(l.runId, l.def.id(), 0, s.player(), s.name(), part.moneyCents(), part.commands()));
                }
            }
        }
        return out;
    }

    /** Pays every prize still owed. One whose payment fails stays owed and is tried again. Blocking. */
    public synchronized void payOwed() {
        try {
            for (EventStore.Owed o : store.owed()) {
                pay(o);
            }
        } catch (SQLException e) {
            plugin.getLogger().log(Level.WARNING, "Could not pay event prizes; they stay owed", e);
        }
    }

    private void pay(EventStore.Owed o) throws SQLException {
        String key = "run" + o.run() + (o.position() == 0 ? ":part:" + o.player() : ":pos" + o.position());
        if (o.cents() > 0) {
            // the ledger applies a key once only, so retrying after a crash can't pay twice
            var r = nexus.ledger().apply("events:" + key, "event prize " + o.event(), List.of(new Leg(o.player(), o.cents() / 100.0)));
            if (!r.ok()) {
                if (warned.add(key)) {
                    plugin.getLogger().warning("Event prize " + key + " for " + o.name() + " could not be paid, will retry: " + r.error());
                }
                return;
            }
        }
        boolean first = nexus.once().claim("events", key, o.player().toString());
        store.paid(o.run(), o.player());
        if (!first) {
            return;
        }
        EventDef d = def(o.event());
        String name = d == null ? o.event() : d.name();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            for (String c : o.commands()) {
                plugin.getServer().dispatchCommand(plugin.getServer().getConsoleSender(), c.replace("%player%", o.name()).replace("%position%", String.valueOf(o.position())));
            }
            Player p = plugin.getServer().getPlayer(o.player());
            if (p != null) {
                ((NexusEvents) plugin).messages().send(p, o.position() == 0 ? "info.joined" : "info.won",
                        dev.nexus.core.message.Placeholders.of("event", name, "position", String.valueOf(o.position())));
            }
        });
    }
}
