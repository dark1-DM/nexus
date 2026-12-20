package dev.nexus.core.version;

import dev.nexus.core.integration.IntegrationService;
import dev.nexus.core.util.NexusLogger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.Plugin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Version checks for the Nexus ecosystem.
 * <ul>
 *     <li>At startup: warns when the server's Minecraft version or the Java version is not one Nexus was built and
 *     tested for (the plugins still try to run).</li>
 *     <li>For modules: {@link #require(Plugin, int)} lets a Nexus plugin refuse to start against a NexusCore whose API
 *     is too old, with a clear message instead of a NoSuchMethodError later.</li>
 *     <li>Optional update check (off by default): fetches a plain-text latest version from a URL the owner sets and
 *     logs when a newer one exists. Runs asynchronously; never downloads anything.</li>
 * </ul>
 */
public final class VersionService {

    /** Raised whenever NexusCore's public API gains methods. Nexus plugins built for this API call require(..., 6). 6 = Nexus 2.0 (PlayerDatabase, backups, StaggeredTask); 7 = meta source for NexusPermissions; 8 = NexusWorld regions and module statistics; 9 = InventoryUtil slot helpers for Trade and Mail; 10 = ledger, once guard, flag registry, admin sections, capabilities, CUSTOM progress; 11 = slot purchases and the daily checklist provider. */
    public static final int API_VERSION = 11;

    /** Java feature version the plugins are compiled for. */
    public static final int REQUIRED_JAVA = 25;

    private final Plugin core;
    private final NexusLogger logger;
    private volatile List<String> supportedMinecraft = List.of("26.3");
    private volatile String latestKnown;

    public VersionService(Plugin core, NexusLogger logger) {
        this.core = core;
        this.logger = logger;
    }

    public void configure(ConfigurationSection section) {
        if (section != null && section.isList("supported-minecraft")) {
            supportedMinecraft = List.copyOf(section.getStringList("supported-minecraft"));
        }
    }

    /** The running Minecraft version, e.g. "26.3". */
    public String minecraftVersion() {
        return core.getServer().getMinecraftVersion();
    }

    public int javaVersion() {
        return Runtime.version().feature();
    }

    public int apiVersion() {
        return API_VERSION;
    }

    /** True when the running Minecraft version starts with one of the supported versions. */
    public boolean isSupportedMinecraft() {
        String running = minecraftVersion();
        for (String v : supportedMinecraft) {
            if (running.equals(v) || running.startsWith(v + ".")) {
                return true;
            }
        }
        return false;
    }

    /** Logs warnings for an untested server or Java version. Returns true when everything is as expected. */
    public boolean checkEnvironment() {
        boolean ok = true;
        if (!isSupportedMinecraft()) {
            logger.warn("This server runs Minecraft " + minecraftVersion() + "; Nexus is built and tested for "
                    + String.join(", ", supportedMinecraft) + ". It will try to run, but report problems with this version.");
            ok = false;
        }
        if (javaVersion() < REQUIRED_JAVA) {
            logger.warn("Java " + javaVersion() + " detected; Nexus needs Java " + REQUIRED_JAVA + " or newer.");
            ok = false;
        }
        return ok;
    }

    /**
     * For Nexus plugins: returns false (and logs why) when NexusCore's API is older than {@code apiVersion}.
     * Call first thing in onEnable and disable the plugin when it returns false.
     */
    public boolean require(Plugin plugin, int apiVersion) {
        if (API_VERSION >= apiVersion) {
            return true;
        }
        plugin.getLogger().severe(plugin.getName() + " needs NexusCore API " + apiVersion + " but NexusCore "
                + core.getPluginMeta().getVersion() + " provides API " + API_VERSION + ". Update NexusCore.");
        return false;
    }

    /** The newest version seen by the update check, or null. */
    public String latestKnown() {
        return latestKnown;
    }

    /**
     * Fetches the latest version string from {@code url} (plain text, first line) and logs when it is newer than the
     * running NexusCore. Asynchronous; failures are logged at debug level only.
     */
    public CompletableFuture<String> checkForUpdate(String url) {
        if (url == null || url.isBlank() || !url.startsWith("https://")) {
            return CompletableFuture.completedFuture(null);
        }
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10))
                .header("User-Agent", "NexusCore/" + core.getPluginMeta().getVersion()).GET().build();
        return client.sendAsync(request, HttpResponse.BodyHandlers.ofString()).thenApply(response -> {
            if (response.statusCode() != 200) {
                logger.debug("Update check returned HTTP " + response.statusCode());
                return null;
            }
            String latest = response.body().lines().findFirst().orElse("").strip();
            if (latest.isEmpty() || latest.length() > 40) {
                return null;
            }
            latestKnown = latest;
            String current = core.getPluginMeta().getVersion();
            if (IntegrationService.compareVersions(latest, current) > 0) {
                logger.info("A newer Nexus version is available: " + latest + " (running " + current + ").");
            }
            return latest;
        }).exceptionally(e -> {
            logger.debug("Update check failed: " + e.getMessage());
            return null;
        });
    }
}
