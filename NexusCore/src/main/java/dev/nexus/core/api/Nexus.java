package dev.nexus.core.api;

/**
 * Static access to the {@link NexusAPI}. The same instance is also registered in Bukkit's
 * ServicesManager under {@code NexusAPI.class}.
 */
@dev.nexus.core.api.ApiStatus.Stable
public final class Nexus {

    private static volatile NexusAPI instance;

    private Nexus() {
    }

    /**
     * @throws IllegalStateException if NexusCore is not enabled
     */
    public static NexusAPI api() {
        NexusAPI api = instance;
        if (api == null) {
            throw new IllegalStateException("NexusCore is not enabled. Add 'depend: [NexusCore]' to your plugin.yml.");
        }
        return api;
    }

    public static boolean isAvailable() {
        return instance != null;
    }

    /** Internal: set by NexusCore on enable/disable. */
    public static void set(NexusAPI api) {
        instance = api;
    }
}
