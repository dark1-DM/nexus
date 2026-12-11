package dev.nexus.analytics;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.LongSupplier;

/** Sessions, samples, counters and the report built from them. Other plugins call {@link #count(String)}. */
public final class AnalyticsService {

    private final Plugin plugin;
    private final AnalyticsStore store;
    private final LongSupplier clock;
    private volatile AnalyticsSettings settings;
    private final Map<UUID, Long> open = new ConcurrentHashMap<>();
    private final Map<UUID, CompletableFuture<Long>> opening = new ConcurrentHashMap<>();
    private final Map<String, LongAdder> pending = new ConcurrentHashMap<>();

    public AnalyticsService(Plugin plugin, AnalyticsStore store, AnalyticsSettings settings, LongSupplier clock) {
        this.plugin = plugin;
        this.store = store;
        this.settings = settings;
        this.clock = clock;
    }

    public AnalyticsStore store() {
        return store;
    }

    public AnalyticsSettings settings() {
        return settings;
    }

    public void update(AnalyticsSettings s) {
        this.settings = s;
    }

    // ---- writing ----

    public void playerJoined(Player p) {
        long now = clock.getAsLong();
        boolean first = !p.hasPlayedBefore();
        boolean bedrock = p.getName().startsWith(".");
        CompletableFuture<Long> f = store.openSession(p.getUniqueId(), now, first, bedrock, settings.serverId());
        opening.put(p.getUniqueId(), f);
        f.thenAccept(id -> {
            open.put(p.getUniqueId(), id);
            opening.remove(p.getUniqueId(), f);
        });
    }

    public void playerLeft(UUID id) {
        long now = clock.getAsLong();
        CompletableFuture<Long> pendingOpen = opening.get(id);
        if (pendingOpen != null) {
            pendingOpen.thenAccept(sid -> {
                store.closeSession(sid, now);
                open.remove(id);
            });
            return;
        }
        Long sid = open.remove(id);
        if (sid != null) {
            store.closeSession(sid, now);
        }
    }

    /** Called once a minute so a crash loses at most that much of a session. */
    public void heartbeat() {
        store.heartbeat(new ArrayList<>(open.values()), clock.getAsLong());
    }

    public void closeAll() {
        long now = clock.getAsLong();
        for (Long sid : open.values()) {
            store.closeSession(sid, now);
        }
        open.clear();
    }

    public void count(String name) {
        count(name, 1);
    }

    /** Adds to a named daily counter, e.g. {@code count("shop.sales")}. Names are cut to 64 characters; past the cap new names are dropped. */
    public void count(String name, long amount) {
        if (name == null || name.isBlank() || amount == 0) {
            return;
        }
        String key = name.length() > 64 ? name.substring(0, 64) : name;
        LongAdder adder = pending.get(key);
        if (adder == null) {
            if (pending.size() >= settings.maxCounterNames()) {
                return;
            }
            adder = pending.computeIfAbsent(key, k -> new LongAdder());
        }
        adder.add(amount);
    }

    public CompletableFuture<Integer> flushCounters() {
        if (pending.isEmpty()) {
            return CompletableFuture.completedFuture(0);
        }
        Map<String, Long> batch = new HashMap<>();
        for (String key : new ArrayList<>(pending.keySet())) {
            LongAdder a = pending.remove(key);
            if (a != null && a.sum() != 0) {
                batch.put(key, a.sum());
            }
        }
        return batch.isEmpty() ? CompletableFuture.completedFuture(0)
                : store.addCounters(dayOf(clock.getAsLong()), settings.serverId(), batch);
    }

    public CompletableFuture<Integer> takeSample(int online, double tps, int memoryMb, int entities) {
        return store.insertSample(new AnalyticsStore.Sample(clock.getAsLong(), settings.serverId(), online, tps, memoryMb, entities));
    }

    public int dayOf(long millis) {
        return (int) Instant.ofEpochMilli(millis).atZone(settings.zone()).toLocalDate().toEpochDay();
    }

    // ---- reading ----

    /** The report for the last {@code days} days including today. */
    public CompletableFuture<Report> report(int days) {
        int n = Math.max(1, Math.min(days, 366));
        ZoneId zone = settings.zone();
        long now = clock.getAsLong();
        LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        LocalDate first = today.minusDays(n - 1L);
        long from = first.atStartOfDay(zone).toInstant().toEpochMilli();
        long to = now + 1;
        return store.sessionsBetween(from, to).thenCombine(store.samplesBetween(from, to), (sessions, samples) -> new Object[]{sessions, samples})
                .thenCombine(store.counterTotals((int) first.toEpochDay(), (int) today.toEpochDay()), (pair, counters) ->
                        build(n, today, first, now, zone, castSessions(pair[0]), castSamples(pair[1]), counters));
    }

    @SuppressWarnings("unchecked")
    private static List<AnalyticsStore.Session> castSessions(Object o) {
        return (List<AnalyticsStore.Session>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<AnalyticsStore.Sample> castSamples(Object o) {
        return (List<AnalyticsStore.Sample>) o;
    }

    static Report build(int days, LocalDate today, LocalDate first, long now, ZoneId zone, List<AnalyticsStore.Session> sessions,
                        List<AnalyticsStore.Sample> samples, Map<String, Long> counters) {
        Map<LocalDate, Set<UUID>> active = new TreeMap<>();
        Map<LocalDate, Set<UUID>> fresh = new TreeMap<>();
        Set<UUID> unique = new HashSet<>();
        long total = 0;
        for (var s : sessions) {
            LocalDate d = Instant.ofEpochMilli(s.joinedAt()).atZone(zone).toLocalDate();
            active.computeIfAbsent(d, k -> new HashSet<>()).add(s.player());
            if (s.first()) {
                fresh.computeIfAbsent(d, k -> new HashSet<>()).add(s.player());
            }
            unique.add(s.player());
            total += Math.max(0, Math.min(s.leftAt(), now) - s.joinedAt());
        }
        // peak concurrent from session overlap (independent of the sample interval)
        List<long[]> edges = new ArrayList<>();
        for (var s : sessions) {
            edges.add(new long[]{s.joinedAt(), 1});
            edges.add(new long[]{Math.max(s.leftAt(), s.joinedAt()), -1});
        }
        edges.sort((a, b) -> a[0] != b[0] ? Long.compare(a[0], b[0]) : Long.compare(a[1], b[1]));
        Map<LocalDate, Integer> peakByDay = new HashMap<>();
        int now0 = 0;
        int peak = 0;
        for (long[] e : edges) {
            now0 += (int) e[1];
            LocalDate d = Instant.ofEpochMilli(e[0]).atZone(zone).toLocalDate();
            peakByDay.merge(d, now0, Math::max);
            peak = Math.max(peak, now0);
        }
        List<Report.Day> daily = new ArrayList<>();
        for (int i = 0; i < days; i++) {
            LocalDate d = first.plusDays(i);
            daily.add(new Report.Day(d, active.getOrDefault(d, Set.of()).size(), fresh.getOrDefault(d, Set.of()).size(), peakByDay.getOrDefault(d, 0)));
        }
        int newPlayers = fresh.values().stream().mapToInt(Set::size).sum();
        double tps = samples.stream().mapToDouble(AnalyticsStore.Sample::tps).filter(t -> t > 0).average().orElse(0);
        Map<String, Long> top = new LinkedHashMap<>();
        counters.entrySet().stream().limit(15).forEach(e -> top.put(e.getKey(), e.getValue()));
        return new Report(days, daily, unique.size(), newPlayers, peak, sessions.isEmpty() ? 0 : total / sessions.size(), total, sessions.size(),
                retention(1, today, fresh, active), retention(7, today, fresh, active), tps, top);
    }

    /** Of the players whose first visit was on day D (with D+offset not in the future), the share that played again on D+offset. */
    static double retention(int offset, LocalDate today, Map<LocalDate, Set<UUID>> fresh, Map<LocalDate, Set<UUID>> active) {
        int cohort = 0;
        int back = 0;
        for (var e : fresh.entrySet()) {
            LocalDate later = e.getKey().plusDays(offset);
            if (later.isAfter(today)) {
                continue;
            }
            Set<UUID> there = active.getOrDefault(later, Set.of());
            for (UUID p : e.getValue()) {
                cohort++;
                if (there.contains(p)) {
                    back++;
                }
            }
        }
        return cohort == 0 ? -1 : 100.0 * back / cohort;
    }

    public int online() {
        return open.size();
    }
}
