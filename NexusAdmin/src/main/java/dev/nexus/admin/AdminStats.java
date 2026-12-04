package dev.nexus.admin;

import dev.nexus.core.integration.IntegrationInfo;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.scheduler.BukkitTask;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Server statistics for the dashboard, refreshed on a timer and served as the {@code admin} placeholders
 * (%nexus_admin_online%, ...). Quick values are read on the main thread; database values are measured asynchronously.
 */
public final class AdminStats {

    private final NexusAdmin plugin;
    private final Map<String, String> values = new ConcurrentHashMap<>();
    private BukkitTask task;

    public AdminStats(NexusAdmin plugin) {
        this.plugin = plugin;
    }

    /** Module statistics are published through {@code modules().statistics(...)} (API 8); nothing to hook. */
    public void hookSources() {
    }

    public void start() {
        stop();
        long period = Math.max(5, plugin.settingsFile().getInt("stats.refresh-seconds", 30)) * 20L;
        task = plugin.getServer().getScheduler().runTaskTimer(plugin, this::refresh, 1L, period);
    }

    public void stop() {
        if (task != null) {
            task.cancel();
            task = null;
        }
    }

    /** Re-reads everything now (main thread); database values follow asynchronously. */
    public void refresh() {
        var nexus = plugin.nexus();
        values.put("online", String.valueOf(Bukkit.getOnlinePlayers().size()));
        values.put("max_players", String.valueOf(Bukkit.getMaxPlayers()));
        values.put("tps", tps());
        values.put("mspt", mspt());
        Runtime rt = Runtime.getRuntime();
        values.put("memory_used", String.valueOf((rt.totalMemory() - rt.freeMemory()) / 1_048_576));
        values.put("memory_max", String.valueOf(rt.maxMemory() / 1_048_576));
        values.put("uptime", nexus.time().formatMillis(ManagementFactory.getRuntimeMXBean().getUptime()));
        int chunks = 0;
        int entities = 0;
        for (World w : Bukkit.getWorlds()) {
            chunks += w.getLoadedChunks().length;
            entities += w.getEntityCount();
        }
        values.put("worlds", String.valueOf(Bukkit.getWorlds().size()));
        values.put("chunks", String.valueOf(chunks));
        values.put("entities", String.valueOf(entities));
        values.put("version", version());
        values.put("modules", String.valueOf(nexus.modules().all().size()));
        values.put("plugins", String.valueOf(NexusAdmin.nexusPlugins().size()));
        List<IntegrationInfo> integrations = nexus.integrations().details();
        values.put("integrations", String.valueOf(integrations.size()));
        values.put("integrations_active", String.valueOf(integrations.stream()
                .filter(i -> i.state() == IntegrationInfo.State.ACTIVE).count()));
        values.put("db_type", nexus.database().type().name());
        values.put("economy_provider", nexus.economy().providerName());
        String total = nexus.placeholders().resolve(null, "economy_total");
        values.put("economy_total", total == null ? "-" : total);
        nexus.modules().collectStatistics(values);
        measureDatabase();
    }

    private void measureDatabase() {
        var db = plugin.nexus().database();
        long start = System.nanoTime();
        db.queryAsync(c -> {
            try (var st = c.createStatement(); var rs = st.executeQuery("SELECT 1")) {
                rs.next();
            }
            long ms = (System.nanoTime() - start) / 1_000_000;
            long players;
            try (var st = c.createStatement();
                 var rs = st.executeQuery("SELECT COUNT(*) FROM " + db.table("players"))) {
                players = rs.next() ? rs.getLong(1) : 0;
            } catch (java.sql.SQLException e) {
                players = -1;
            }
            long log;
            try (var st = c.createStatement();
                 var rs = st.executeQuery("SELECT COUNT(*) FROM " + db.table("admin_log"))) {
                log = rs.next() ? rs.getLong(1) : 0;
            } catch (java.sql.SQLException e) {
                log = -1;
            }
            values.put("db_ping", String.valueOf(ms));
            values.put("players_total", players < 0 ? "?" : String.valueOf(players));
            values.put("log_entries", log < 0 ? "?" : String.valueOf(log));
            return null;
        }).exceptionally(e -> {
            values.put("db_ping", "error");
            return null;
        });
    }

    static String tps() {
        try {
            return String.format(Locale.ROOT, "%.1f", Math.min(20.0, Bukkit.getTPS()[0]));
        } catch (RuntimeException | LinkageError e) {
            return "?";
        }
    }

    static String mspt() {
        try {
            return String.format(Locale.ROOT, "%.1f", Bukkit.getAverageTickTime());
        } catch (RuntimeException | LinkageError e) {
            return "?";
        }
    }

    static String version() {
        try {
            return Bukkit.getMinecraftVersion();
        } catch (RuntimeException | LinkageError e) {
            return Bukkit.getBukkitVersion();
        }
    }

    /** A statistic, or "-" when unknown. */
    public String get(String key) {
        return values.getOrDefault(key, "-");
    }

    public Map<String, String> all() {
        return Map.copyOf(values);
    }
}
