package dev.nexus.core.placeholder;

import dev.nexus.core.integration.IntegrationService;
import dev.nexus.core.util.NexusLogger;
import org.bukkit.OfflinePlayer;
import org.bukkit.plugin.Plugin;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Registry for Nexus placeholders. Every Nexus plugin registers a namespace, and NexusCore exposes
 * them all through one PlaceholderAPI expansion with the identifier {@code nexus}:
 * {@code %nexus_homes_count%} resolves through the provider registered as {@code homes}.
 */
@dev.nexus.core.api.ApiStatus.Stable
public final class PlaceholderService {

    private final Plugin plugin;
    private final IntegrationService integrations;
    private final NexusLogger logger;
    private final Map<String, PlaceholderProvider> providers = new ConcurrentHashMap<>();
    private Object expansion; // NexusExpansion, kept as Object so PlaceholderAPI stays optional

    public PlaceholderService(Plugin plugin, IntegrationService integrations, NexusLogger logger) {
        this.plugin = plugin;
        this.integrations = integrations;
        this.logger = logger;
    }

    public void register(String namespace, PlaceholderProvider provider) {
        String key = namespace.toLowerCase(Locale.ROOT);
        if (key.contains("_")) {
            throw new IllegalArgumentException("Placeholder namespace may not contain '_': " + namespace);
        }
        providers.put(key, provider);
    }

    public void unregister(String namespace) {
        providers.remove(namespace.toLowerCase(Locale.ROOT));
    }

    public Set<String> namespaces() {
        return Set.copyOf(providers.keySet());
    }

    /**
     * Resolves {@code <namespace>_<params>} directly (without PlaceholderAPI).
     *
     * @return the value or {@code null} if unknown
     */
    public String resolve(OfflinePlayer player, String identifier) {
        String id = identifier.toLowerCase(Locale.ROOT);
        int split = id.indexOf('_');
        String namespace = split < 0 ? id : id.substring(0, split);
        String params = split < 0 ? "" : id.substring(split + 1);
        PlaceholderProvider provider = providers.get(namespace);
        if (provider == null) {
            return null;
        }
        try {
            return provider.resolve(player, params);
        } catch (RuntimeException e) {
            logger.warn("Placeholder %nexus_" + identifier + "% threw an error", e);
            return null;
        }
    }

    /** Registers the {@code nexus} expansion with PlaceholderAPI if it is installed. */
    public void hookPlaceholderApi() {
        if (expansion != null || !integrations.isActive(IntegrationService.PLACEHOLDER_API)) {
            return;
        }
        try {
            NexusExpansion e = new NexusExpansion(plugin, this);
            if (e.register()) {
                expansion = e;
                logger.info("Registered PlaceholderAPI expansion %nexus_...%");
            } else {
                logger.warn("PlaceholderAPI refused the nexus expansion.");
            }
        } catch (LinkageError | RuntimeException e) {
            logger.warn("Could not register PlaceholderAPI expansion: " + e.getMessage());
        }
    }

    public void unhookPlaceholderApi() {
        if (expansion instanceof NexusExpansion e) {
            try {
                e.unregister();
            } catch (LinkageError | RuntimeException ignored) {
                // PlaceholderAPI already gone
            }
        }
        expansion = null;
    }
}
