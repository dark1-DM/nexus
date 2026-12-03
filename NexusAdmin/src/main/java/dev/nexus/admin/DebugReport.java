package dev.nexus.admin;

import dev.nexus.core.api.NexusModule;
import dev.nexus.core.integration.IntegrationInfo;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.NexusLogger;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;

/**
 * One text file with what support needs: versions, plugins, Nexus modules, integrations, database and statistics.
 * Gathered on the main thread, written asynchronously. Passwords, tokens and webhook URLs are masked; config files
 * are not copied.
 */
public final class DebugReport {

    private DebugReport() {
    }

    /** The report text (main thread). */
    static String build(NexusAdmin plugin) {
        StringBuilder sb = new StringBuilder();
        sb.append("Nexus debug report - ").append(new Date()).append("\n\n");
        sb.append("Server: ").append(Bukkit.getName()).append(' ').append(Bukkit.getVersion()).append('\n');
        sb.append("Minecraft: ").append(AdminStats.version()).append('\n');
        sb.append("Java: ").append(System.getProperty("java.version")).append(" (").append(System.getProperty("java.vendor"))
                .append(")\n");
        sb.append("OS: ").append(System.getProperty("os.name")).append(' ').append(System.getProperty("os.arch")).append('\n');
        sb.append("NexusCore: ").append(plugin.nexus().version()).append(", API ")
                .append(dev.nexus.core.version.VersionService.API_VERSION).append('\n');
        sb.append("Database: ").append(plugin.nexus().database().type()).append('\n');
        sb.append("Economy: ").append(plugin.nexus().economy().providerName()).append('\n');
        sb.append("Debug logging: ").append(plugin.nexus().logger().isDebug()).append("\n\n");
        sb.append("== Nexus modules\n");
        for (NexusModule m : plugin.nexus().modules().all()) {
            sb.append("  ").append(m.id()).append(": ").append(m.name()).append(' ').append(m.version()).append('\n');
        }
        sb.append("\n== Integrations\n");
        for (IntegrationInfo i : plugin.nexus().integrations().details()) {
            sb.append("  ").append(i.name()).append(": ").append(i.state()).append(i.version() == null ? "" : " " + i.version())
                    .append(" (mode ").append(i.mode()).append(")\n");
        }
        sb.append("\n== Plugins\n");
        for (Plugin p : Bukkit.getPluginManager().getPlugins()) {
            sb.append("  ").append(p.getName()).append(' ').append(p.getPluginMeta().getVersion())
                    .append(p.isEnabled() ? "" : " (DISABLED)").append('\n');
        }
        sb.append("\n== Statistics\n");
        Map<String, String> stats = new TreeMap<>(plugin.stats().all());
        stats.forEach((k, v) -> sb.append("  ").append(k).append(": ").append(v).append('\n'));
        return NexusLogger.mask(sb.toString());
    }

    /** Writes a report for an admin; tells them where it is. */
    public static CompletableFuture<File> write(NexusAdmin plugin, Player player) {
        String text = build(plugin);
        File folder = new File(plugin.getDataFolder(), plugin.settingsFile().getString("debug.report-folder", "reports")
                .replace("..", ""));
        File file = new File(folder, "debug-" + new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(new Date()) + ".txt");
        CompletableFuture<File> result = new CompletableFuture<>();
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                Files.createDirectories(folder.toPath());
                Files.writeString(file.toPath(), text, StandardCharsets.UTF_8);
                result.complete(file);
            } catch (IOException e) {
                result.completeExceptionally(e);
            }
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                String who = player == null ? "CONSOLE" : player.getName();
                if (result.isCompletedExceptionally()) {
                    if (player != null) {
                        plugin.messages().send(player, "report-failed", Placeholders.of("error", "I/O error"));
                    }
                    return;
                }
                plugin.nexus().audit().record(player == null ? null : player.getUniqueId(), who, plugin.getName(),
                        "admin.debug-report", "", file.getName());
                String path = "plugins/" + plugin.getName() + "/" + folder.getName() + "/" + file.getName();
                if (player != null) {
                    plugin.messages().send(player, "report-written", Placeholders.of("file", path));
                } else {
                    plugin.getLogger().info("Debug report written to " + path);
                }
            });
        });
        return result;
    }
}
