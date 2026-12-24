package dev.nexus.panels;

import dev.nexus.analytics.NexusAnalytics;
import dev.nexus.analytics.Report;
import dev.nexus.pluginmanager.NexusPluginManager;
import dev.nexus.pluginmanager.errors.ErrorGroup;
import dev.nexus.pluginmanager.perf.ServerMetrics;
import org.bukkit.Bukkit;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Numbers for the server health panel. Server figures come from NexusPluginManager's {@link ServerMetrics} when it runs
 * (the same ones its performance page shows); without it only the basics are read. Plugin errors and the week's player
 * numbers need NexusPluginManager and NexusAnalytics. This class is only loaded by the panel, and only touches those
 * plugins after checking they are enabled.
 */
public final class HealthSource {

    /** A figure the server could not give is NaN (or -1 for counts). */
    public record Health(double tps1, double tps5, double tps15, double mspt, long usedMb, long maxMb, long uptimeSeconds,
                         int online, int chunks, int entities, int errorGroups, long errorCount, String worstPlugin) {
    }

    private HealthSource() {
    }

    /** Main thread only. */
    public static Health read() {
        double tps1 = Double.NaN;
        double tps5 = Double.NaN;
        double tps15 = Double.NaN;
        double mspt = Double.NaN;
        long used;
        long max;
        long uptime = -1;
        int chunks = -1;
        int entities = -1;
        int online = Bukkit.getOnlinePlayers().size();
        if (Bukkit.getPluginManager().isPluginEnabled("NexusPluginManager")) {
            ServerMetrics m = ServerMetrics.read(Bukkit.getServer());
            tps1 = m.tps1m().orElse(Double.NaN);
            tps5 = m.tps5m().orElse(Double.NaN);
            tps15 = m.tps15m().orElse(Double.NaN);
            mspt = m.msptAverage().orElse(Double.NaN);
            used = m.usedMemoryMb();
            max = m.maxMemoryMb();
            uptime = m.uptimeSeconds();
            online = m.onlinePlayers();
            chunks = m.worlds().stream().mapToInt(ServerMetrics.WorldMetrics::chunks).filter(c -> c >= 0).sum();
            entities = m.worlds().stream().mapToInt(ServerMetrics.WorldMetrics::entities).filter(c -> c >= 0).sum();
        } else {
            try {
                double[] tps = Bukkit.getTPS();
                tps1 = tps.length > 0 ? tps[0] : Double.NaN;
                tps5 = tps.length > 1 ? tps[1] : Double.NaN;
                tps15 = tps.length > 2 ? tps[2] : Double.NaN;
                mspt = Bukkit.getAverageTickTime();
            } catch (RuntimeException | LinkageError e) {
                // a server that does not report tick figures: they stay unknown
            }
            Runtime rt = Runtime.getRuntime();
            used = (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
            max = rt.maxMemory() / (1024 * 1024);
        }
        int groups = -1;
        long count = 0;
        String worst = "";
        if (Bukkit.getPluginManager().getPlugin("NexusPluginManager") instanceof NexusPluginManager pm && pm.errors() != null
                && pm.errors().running()) {
            List<ErrorGroup> list = pm.errors().collector().groups();
            groups = list.size();
            Map<String, Long> perPlugin = new HashMap<>();
            for (ErrorGroup g : list) {
                count += g.count();
                perPlugin.merge(g.plugin(), g.count(), Long::sum);
            }
            worst = perPlugin.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse("");
        }
        return new Health(tps1, tps5, tps15, mspt, used, max, uptime, online, chunks, entities, groups, count, worst);
    }

    /** The last seven days of player numbers, or null when NexusAnalytics is not running. */
    public static CompletableFuture<Report> week() {
        if (Bukkit.getPluginManager().getPlugin("NexusAnalytics") instanceof NexusAnalytics a && a.service() != null) {
            return a.service().report(7);
        }
        return CompletableFuture.completedFuture(null);
    }
}
