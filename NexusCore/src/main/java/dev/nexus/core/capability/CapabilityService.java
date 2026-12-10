package dev.nexus.core.capability;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Plugins announce what they can do ("network.bus", "ledger.atomic", "instances.create") and others ask before
 * using it, instead of checking plugin names. A capability is provided by one or more plugins.
 *
 * @since API 10
 */
public final class CapabilityService {

    private final Map<String, Set<String>> providers = new ConcurrentHashMap<>();

    public void provide(String capability, String plugin) {
        providers.computeIfAbsent(norm(capability), k -> ConcurrentHashMap.newKeySet()).add(plugin);
    }

    /** Removes every capability a plugin provided (call on disable). */
    public void withdrawAll(String plugin) {
        providers.values().forEach(s -> s.remove(plugin));
        providers.values().removeIf(Set::isEmpty);
    }

    public boolean has(String capability) {
        Set<String> s = providers.get(norm(capability));
        return s != null && !s.isEmpty();
    }

    public Set<String> providersOf(String capability) {
        Set<String> s = providers.get(norm(capability));
        return s == null ? Set.of() : Set.copyOf(s);
    }

    /** All capabilities with their providers, sorted, for diagnostics. */
    public Map<String, Set<String>> all() {
        Map<String, Set<String>> out = new TreeMap<>();
        providers.forEach((k, v) -> out.put(k, Set.copyOf(v)));
        return Collections.unmodifiableMap(out);
    }

    private static String norm(String c) {
        if (c == null || c.isBlank()) {
            throw new IllegalArgumentException("capability must not be blank");
        }
        return c.toLowerCase(java.util.Locale.ROOT);
    }
}
