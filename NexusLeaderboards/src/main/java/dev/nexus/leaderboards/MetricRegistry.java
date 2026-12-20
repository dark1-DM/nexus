package dev.nexus.leaderboards;

import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Rankings by id. Other plugins register theirs through {@link LeaderboardService#registry()}. */
public final class MetricRegistry {

    private final Map<String, Metric> metrics = new LinkedHashMap<>();

    public synchronized void register(Metric metric) {
        metrics.put(metric.id(), metric);
    }

    /** Removes every metric of {@code owner}; call from the owner's onDisable. */
    public synchronized void unregisterAll(Plugin owner) {
        metrics.values().removeIf(m -> m.owner() == owner);
    }

    public synchronized Metric get(String id) {
        return id == null ? null : metrics.get(id.toLowerCase(java.util.Locale.ROOT));
    }

    public synchronized Collection<Metric> all() {
        return new ArrayList<>(metrics.values());
    }

    public synchronized List<String> ids() {
        return new ArrayList<>(metrics.keySet());
    }
}
