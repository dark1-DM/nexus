package dev.nexus.pluginmanager.updates;

import dev.nexus.core.config.ConfigFile;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

/**
 * Holds the configured update sources and the results of checks (in memory only; lost on restart). Does nothing
 * unless {@code updates.enabled} is true. Checks are blocking and must be called off the main thread.
 */
public final class UpdateService {

    private final ConfigFile config;
    private final UpdateChecker checker;
    private final LongSupplier clock;
    private final Map<String, UpdateResult> cache = new ConcurrentHashMap<>();

    public UpdateService(ConfigFile config, UpdateChecker checker, LongSupplier clock) {
        this.config = config;
        this.checker = checker;
        this.clock = clock;
    }

    public boolean enabled() {
        return config.getBoolean("updates.enabled", false);
    }

    /** Configured sources by plugin name (invalid entries are skipped and reported by {@link #invalidSources()}). */
    public Map<String, UpdateSource> sources() {
        Map<String, UpdateSource> out = new LinkedHashMap<>();
        for (String key : config.getKeys("updates.sources")) {
            UpdateSource.parse(config.getString("updates.sources." + key, "")).ifPresent(s -> out.put(key, s));
        }
        return out;
    }

    /** Plugin names whose configured source could not be understood. */
    public List<String> invalidSources() {
        List<String> bad = new ArrayList<>();
        for (String key : config.getKeys("updates.sources")) {
            if (UpdateSource.parse(config.getString("updates.sources." + key, "")).isEmpty()) {
                bad.add(key);
            }
        }
        return bad;
    }

    /** Checks one plugin now (ignores the cache). */
    public UpdateResult check(String plugin, String installed) {
        UpdateSource source = sources().entrySet().stream().filter(e -> e.getKey().equalsIgnoreCase(plugin))
                .map(Map.Entry::getValue).findFirst().orElse(null);
        long now = clock.getAsLong();
        UpdateResult result = source == null
                ? new UpdateResult(plugin, installed, "", UpdateResult.Status.NO_SOURCE, "", now, "", "")
                : checker.check(plugin, installed, source, now);
        cache.put(plugin.toLowerCase(java.util.Locale.ROOT), result);
        return result;
    }

    /** Stores a result as if a check had produced it (used by tests and previews; no network). */
    public void remember(UpdateResult result) {
        cache.put(result.plugin().toLowerCase(java.util.Locale.ROOT), result);
    }

    /** The last result for a plugin, if it was checked since the server started. */
    public Optional<UpdateResult> last(String plugin) {
        return Optional.ofNullable(cache.get(plugin.toLowerCase(java.util.Locale.ROOT)));
    }

    public List<UpdateResult> all() {
        return cache.values().stream().sorted((a, b) -> a.plugin().compareToIgnoreCase(b.plugin())).toList();
    }
}
