package dev.nexus.core.api;

import dev.nexus.core.util.NexusLogger;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentSkipListMap;

/** Tracks which Nexus plugins are running. */
@dev.nexus.core.api.ApiStatus.Stable
public final class ModuleRegistry {

    private final NexusLogger logger;
    private final Map<String, NexusModule> modules = new ConcurrentSkipListMap<>();

    public ModuleRegistry(NexusLogger logger) {
        this.logger = logger;
    }

    public NexusModule register(Plugin plugin, String id, Runnable reloader) {
        String key = id.toLowerCase(Locale.ROOT);
        NexusModule module = new NexusModule(plugin, key, reloader);
        NexusModule previous = modules.put(key, module);
        if (previous != null && previous.plugin() != plugin) {
            logger.warn("Module id '" + key + "' was registered by " + previous.name() + " and is now taken by " + plugin.getName());
        }
        logger.info("Registered module " + plugin.getName() + " v" + module.version() + " (" + key + ")");
        return module;
    }

    public void unregister(Plugin plugin) {
        modules.values().removeIf(m -> m.plugin() == plugin);
        statistics.keySet().removeIf(p -> p == plugin);
    }

    private final Map<Plugin, java.util.function.Consumer<Map<String, String>>> statistics =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * Publishes a plugin's dashboard statistics (NexusAdmin shows them as {@code %nexus_admin_<key>%}). The collector
     * runs on the main thread and puts plain string values, e.g. {@code out.put("warps", "12")}. API 8.
     */
    public void statistics(Plugin plugin, java.util.function.Consumer<Map<String, String>> collector) {
        statistics.put(plugin, collector);
    }

    /** Runs every published statistics collector; a failing one is skipped. API 8. */
    public void collectStatistics(Map<String, String> out) {
        statistics.forEach((plugin, collector) -> {
            try {
                collector.accept(out);
            } catch (RuntimeException | LinkageError e) {
                logger.debug("Statistics of " + plugin.getName() + " failed: " + e);
            }
        });
    }

    public Optional<NexusModule> get(String id) {
        return Optional.ofNullable(modules.get(id.toLowerCase(Locale.ROOT)));
    }

    public Collection<NexusModule> all() {
        return List.copyOf(modules.values());
    }

    /**
     * Reloads every module, isolating failures.
     *
     * @return ids of modules that failed to reload
     */
    public List<String> reloadAll() {
        List<String> failed = new ArrayList<>();
        for (NexusModule module : all()) {
            if (!reload(module)) {
                failed.add(module.id());
            }
        }
        return failed;
    }

    public boolean reload(NexusModule module) {
        try {
            module.reloader().run();
            return true;
        } catch (RuntimeException e) {
            logger.error("Failed to reload module " + module.name(), e);
            return false;
        }
    }
}
