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
