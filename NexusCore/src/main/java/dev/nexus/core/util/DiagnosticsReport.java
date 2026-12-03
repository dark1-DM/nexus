package dev.nexus.core.util;

import dev.nexus.core.NexusCore;
import dev.nexus.core.api.NexusModule;
import dev.nexus.core.config.ConfigValidator;
import dev.nexus.core.integration.IntegrationInfo;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * A plain-text report of the server and every Nexus plugin, for bug reports and support: versions, performance,
 * plugins, integrations, database state and config problems. It never contains config values, so passwords, tokens
 * and webhook URLs stay out of it. Written to {@code plugins/NexusCore/diagnostics/}.
 *
 * @since 2.0
 */
@dev.nexus.core.api.ApiStatus.Experimental
public final class DiagnosticsReport {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT);
    private static final int KEEP = 10;

    private DiagnosticsReport() {
    }

    /** Gathers the report (main thread), then reads the database and writes the file in the background. */
    public static CompletableFuture<File> write(NexusCore core) {
        String main = gatherMainThread(core);
        long start = System.nanoTime();
        return core.database().schemaVersionsAsync().handle((versions, error) -> {
            long pingMs = (System.nanoTime() - start) / 1_000_000;
            StringBuilder sb = new StringBuilder(main);
            section(sb, "Database");
            line(sb, "Type", core.database().type().name());
            line(sb, "Pool", core.database().poolStats());
            line(sb, "Round trip", error == null ? pingMs + " ms" : "FAILED: " + rootMessage(error));
            line(sb, "Players with queued writes", String.valueOf(core.database().playersWithQueuedWork()));
            if (versions != null) {
                versions.forEach((ns, v) -> line(sb, "Schema " + ns, "v" + v));
            }
            List<File> backups = core.backups().list();
            line(sb, "Backups", backups.size() + (backups.isEmpty() ? "" : ", newest " + backups.getFirst().getName()));
            return sb.toString();
        }).thenApply(text -> {
            File folder = new File(core.getDataFolder(), "diagnostics");
            File file = new File(folder, "report-" + LocalDateTime.now().format(STAMP) + ".txt");
            try {
                Files.createDirectories(folder.toPath());
                Files.writeString(file.toPath(), text, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
            prune(folder, core.nexusLogger());
            return file;
        });
    }

    /** Everything that must be read on the main thread. Package-private for tests. */
    static String gatherMainThread(NexusCore core) {
        StringBuilder sb = new StringBuilder();
        sb.append("Nexus diagnostics report, ").append(LocalDateTime.now().withNano(0)).append('\n');
        section(sb, "Server");
        var versions = core.versions();
        line(sb, "NexusCore", core.version() + " (API " + versions.apiVersion() + ")");
        line(sb, "Server", Bukkit.getName() + " " + Bukkit.getVersion());
        line(sb, "Minecraft", versions.minecraftVersion() + (versions.isSupportedMinecraft() ? "" : "  <- not a tested version"));
        line(sb, "Java", Runtime.version() + " (" + System.getProperty("java.vendor") + ")"
                + (versions.javaVersion() < dev.nexus.core.version.VersionService.REQUIRED_JAVA ? "  <- too old" : ""));
        line(sb, "OS", System.getProperty("os.name") + " " + System.getProperty("os.arch") + ", "
                + Runtime.getRuntime().availableProcessors() + " CPUs");
        Runtime rt = Runtime.getRuntime();
        long mb = 1024 * 1024;
        line(sb, "Memory", (rt.totalMemory() - rt.freeMemory()) / mb + " MB used of " + rt.maxMemory() / mb + " MB max");
        line(sb, "Uptime", core.time().formatSeconds(ManagementFactory.getRuntimeMXBean().getUptime() / 1000));
        line(sb, "TPS (1m, 5m, 15m)", safe(() -> {
            double[] tps = Bukkit.getTPS();
            return String.format(Locale.ROOT, "%.2f, %.2f, %.2f", tps[0], tps[1], tps[2]);
        }));
        line(sb, "Average tick", safe(() -> String.format(Locale.ROOT, "%.2f ms", Bukkit.getAverageTickTime())));
        line(sb, "Players online", Bukkit.getOnlinePlayers().size() + " / " + Bukkit.getMaxPlayers());
        for (World w : Bukkit.getWorlds()) {
            line(sb, "World " + w.getName(), safe(() -> w.getEnvironment() + ", " + w.getLoadedChunks().length + " chunks, "
                    + w.getEntityCount() + " entities, " + w.getPlayers().size() + " players"));
        }

        section(sb, "Nexus modules");
        for (NexusModule m : core.modules().all()) {
            line(sb, m.name(), m.version() + " (id " + m.id() + ")");
        }

        section(sb, "Plugins");
        Plugin[] plugins = Bukkit.getPluginManager().getPlugins();
        Arrays.sort(plugins, Comparator.comparing(p -> p.getName().toLowerCase(Locale.ROOT)));
        for (Plugin p : plugins) {
            line(sb, p.getName(), p.getPluginMeta().getVersion() + (p.isEnabled() ? "" : "  <- DISABLED"));
        }

        section(sb, "Integrations");
        for (IntegrationInfo info : core.integrations().details()) {
            if (info.state() != IntegrationInfo.State.MISSING) {
                line(sb, info.name(), info.state() + " " + info.version()
                        + (info.state() == IntegrationInfo.State.OUTDATED ? " (needs " + info.minVersion() + "+)" : ""));
            }
        }

        section(sb, "Config check");
        List<ConfigValidator.Issue> issues = ConfigValidator.validate(core.configs().all());
        if (issues.isEmpty()) {
            sb.append("  No problems found in ").append(core.configs().all().size()).append(" files.\n");
        }
        for (ConfigValidator.Issue issue : issues) {
            sb.append("  ").append(issue).append('\n');
        }

        section(sb, "Settings");
        Map<String, Object> safe = new java.util.LinkedHashMap<>();
        safe.put("debug", core.nexusLogger().isDebug());
        safe.put("autosave-interval-seconds", core.coreConfig().getLong("player-data.autosave-interval-seconds", 300));
        safe.put("backups.interval-hours", core.coreConfig().getLong("backups.interval-hours", 0));
        safe.put("backups.keep", core.coreConfig().getInt("backups.keep", 10));
        safe.forEach((k, v) -> line(sb, k, String.valueOf(v)));
        return sb.toString();
    }

    /** One value that the server can't provide doesn't stop the rest of the report. */
    private static String safe(java.util.function.Supplier<String> value) {
        try {
            return value.get();
        } catch (RuntimeException | LinkageError e) {
            return "unavailable (" + e.getClass().getSimpleName() + ")";
        }
    }

    private static void section(StringBuilder sb, String title) {
        sb.append('\n').append("== ").append(title).append(" ==\n");
    }

    private static void line(StringBuilder sb, String key, String value) {
        sb.append("  ").append(key).append(": ").append(value).append('\n');
    }

    private static String rootMessage(Throwable t) {
        while (t.getCause() != null) {
            t = t.getCause();
        }
        return t.getClass().getSimpleName() + ": " + t.getMessage();
    }

    private static void prune(File folder, NexusLogger logger) {
        File[] files = folder.listFiles((dir, name) -> name.startsWith("report-") && name.endsWith(".txt"));
        if (files == null || files.length <= KEEP) {
            return;
        }
        Arrays.sort(files, Comparator.comparing(File::getName).reversed());
        for (int i = KEEP; i < files.length; i++) {
            if (!files[i].delete()) {
                logger.warn("Could not delete old diagnostics report " + files[i].getName());
            }
        }
    }
}
