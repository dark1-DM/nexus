package dev.nexus.leaderboards;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.config.ConfigFile;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Keeps one snapshot per metric and refreshes each on its own interval. Reading a ranking never touches the
 * database: placeholders, menus and holograms all read the snapshot.
 */
public final class LeaderboardService {

    public static final int MAX_SIZE = 100;

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final MetricRegistry registry = new MetricRegistry();
    private final Map<String, Snapshot> snapshots = new ConcurrentHashMap<>();
    private final Map<String, AtomicBoolean> running = new ConcurrentHashMap<>();
    private final StatTracker tracker;
    private ConfigFile config;
    private BukkitTask task;

    public LeaderboardService(Plugin plugin, NexusAPI nexus, StatTracker tracker, ConfigFile config) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.tracker = tracker;
        this.config = config;
    }

    public void config(ConfigFile config) {
        this.config = config;
    }

    public MetricRegistry registry() {
        return registry;
    }

    public StatTracker stats() {
        return tracker;
    }

    public boolean enabled(Metric m) {
        return config.getBoolean("metrics." + m.id() + ".enabled", true);
    }

    public String displayName(Metric m) {
        return config.getString("metrics." + m.id() + ".name", m.name());
    }

    public int size(Metric m) {
        return Math.max(1, Math.min(MAX_SIZE, config.getInt("metrics." + m.id() + ".size", config.getInt("board-size", 10))));
    }

    public long intervalMillis(Metric m) {
        return Math.max(5, config.getLong("metrics." + m.id() + ".interval-seconds", config.getLong("update-interval-seconds", 60))) * 1000L;
    }

    public org.bukkit.Material icon(Metric m) {
        org.bukkit.Material material = org.bukkit.Material.matchMaterial(config.getString("metrics." + m.id() + ".icon", ""));
        return material == null ? m.icon() : material;
    }

    public void start() {
        stop();
        // one cheap check per second; the work happens in the sources, off the main thread where they can
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::refreshDue, 20L, 20L);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    private void refreshDue() {
        long now = System.currentTimeMillis();
        for (Metric m : registry.all()) {
            if (enabled(m) && now - snapshot(m.id()).at() >= intervalMillis(m)) {
                refresh(m);
            }
        }
    }

    /** Recomputes a ranking now. Overlapping refreshes of the same metric are skipped. */
    public CompletableFuture<Snapshot> refresh(Metric m) {
        AtomicBoolean flag = running.computeIfAbsent(m.id(), k -> new AtomicBoolean());
        if (!flag.compareAndSet(false, true)) {
            return CompletableFuture.completedFuture(snapshot(m.id()));
        }
        CompletableFuture<List<Entry>> source;
        try {
            source = m.source().load(size(m));
        } catch (RuntimeException e) {
            flag.set(false);
            return CompletableFuture.failedFuture(e);
        }
        return source.handle((list, error) -> {
            flag.set(false);
            if (error != null) {
                plugin.getLogger().warning("Ranking " + m.id() + " could not be updated: " + (error.getCause() != null ? error.getCause().getMessage() : error.getMessage()));
                // a failed run is tried again at the next interval; the old snapshot stays
                snapshots.merge(m.id(), new Snapshot(List.of(), System.currentTimeMillis()), (old, fresh) -> new Snapshot(old.entries(), fresh.at()));
                return snapshot(m.id());
            }
            Snapshot s = new Snapshot(List.copyOf(list.size() > size(m) ? list.subList(0, size(m)) : list), System.currentTimeMillis());
            snapshots.put(m.id(), s);
            return s;
        });
    }

    public CompletableFuture<Void> refreshAll() {
        return CompletableFuture.allOf(registry.all().stream().filter(this::enabled).map(this::refresh).toArray(CompletableFuture[]::new));
    }

    public Snapshot snapshot(String metricId) {
        return snapshots.getOrDefault(metricId.toLowerCase(Locale.ROOT), Snapshot.EMPTY);
    }

    public List<Entry> top(String metricId) {
        return snapshot(metricId).entries();
    }

    /** The entry at a 1-based rank, or null. */
    public Entry at(String metricId, int rank) {
        List<Entry> list = top(metricId);
        return rank >= 1 && rank <= list.size() ? list.get(rank - 1) : null;
    }

    /** 1-based rank of {@code id} within the snapshot, or -1 when not in it. */
    public int rankOf(String metricId, UUID id) {
        List<Entry> list = top(metricId);
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id().equals(id)) {
                return i + 1;
            }
        }
        return -1;
    }

    public String format(Metric m, double value) {
        return switch (m.format()) {
            case MONEY -> nexus.economy().format(value);
            case DURATION -> nexus.time().formatSeconds((long) value);
            case RATIO -> String.format(Locale.ROOT, "%.2f", value);
            case NUMBER -> value == Math.rint(value) ? String.valueOf((long) value) : String.format(Locale.ROOT, "%.2f", value);
        };
    }

    /**
     * Placeholder values below {@code %nexus_lb_...%}: {@code <metric>_<rank>_<name|value|uuid>}, {@code <metric>_rank} and
     * {@code <metric>_value} for the asking player, where the value is read from their own counters when they are not in the
     * snapshot.
     */
    public String placeholder(org.bukkit.OfflinePlayer player, String params) {
        String[] p = params.split("_");
        Metric m = registry.get(p[0]);
        if (m == null || !enabled(m)) {
            return null;
        }
        String empty = config.getString("placeholders.empty", "-");
        if (p.length == 3 && p[1].matches("\\d{1,3}")) {
            Entry e = at(m.id(), Integer.parseInt(p[1]));
            return switch (p[2]) {
                case "name", "player" -> e == null ? empty : e.name();
                case "value" -> e == null ? empty : format(m, e.value());
                case "raw" -> e == null ? "0" : String.valueOf(e.value());
                case "uuid" -> e == null ? "" : e.id().toString();
                default -> null;
            };
        }
        if (p.length == 2 && player != null) {
            int rank = rankOf(m.id(), player.getUniqueId());
            return switch (p[1]) {
                case "rank" -> rank < 0 ? empty : String.valueOf(rank);
                case "value" -> {
                    Entry e = rank < 0 ? null : at(m.id(), rank);
                    yield e == null ? empty : format(m, e.value());
                }
                default -> null;
            };
        }
        return p.length == 2 ? empty : null;
    }

    /** Placeholder values below {@code %nexus_stats_...%}. */
    public String statPlaceholder(org.bukkit.OfflinePlayer player, String params) {
        if (player == null) {
            return "0";
        }
        Stats s = tracker.stats(player.getUniqueId());
        return switch (params) {
            case "kills" -> String.valueOf(s.kills());
            case "deaths" -> String.valueOf(s.deaths());
            case "killstreak", "streak" -> String.valueOf(s.streak());
            case "bestkillstreak", "beststreak" -> String.valueOf(s.bestStreak());
            case "kdr" -> String.format(Locale.ROOT, "%.2f", s.kdr());
            default -> null;
        };
    }
}
