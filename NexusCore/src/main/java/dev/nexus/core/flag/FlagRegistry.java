package dev.nexus.core.flag;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Central list of flags Nexus plugins define, so NexusWorld (and any region provider) can offer them and plugins
 * can query one id without hard-coding each other. A flag id belongs to the first plugin that registers it.
 *
 * @since API 10
 */
public final class FlagRegistry {

    private final Map<String, FlagDefinition> flags = new ConcurrentHashMap<>();

    /** Registers a flag; returns false when another plugin already owns that id (same owner re-registering is fine). */
    public boolean register(FlagDefinition flag) {
        FlagDefinition existing = flags.putIfAbsent(flag.id(), flag);
        return existing == null || existing.owner().equals(flag.owner());
    }

    public Optional<FlagDefinition> get(String id) {
        return Optional.ofNullable(flags.get(id));
    }

    public List<FlagDefinition> all() {
        List<FlagDefinition> out = new ArrayList<>(flags.values());
        out.sort(Comparator.comparing(FlagDefinition::id));
        return out;
    }

    public void unregisterAll(String owner) {
        flags.values().removeIf(f -> f.owner().equals(owner));
    }
}
