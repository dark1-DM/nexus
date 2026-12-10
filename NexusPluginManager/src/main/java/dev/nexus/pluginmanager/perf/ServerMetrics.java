package dev.nexus.pluginmanager.perf;

import org.bukkit.Server;
import org.bukkit.World;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;

/**
 * Server numbers read through Paper's own API at the moment of the call. A value the server does not provide is
 * reported as unavailable rather than invented. Per-plugin tick cost is not part of Paper's API, so it is not here.
 *
 * @param tps1m          ticks per second averaged over 1 minute (empty if unavailable)
 * @param tps5m          over 5 minutes
 * @param tps15m         over 15 minutes
 * @param msptAverage    average tick time in milliseconds (empty if unavailable)
 * @param usedMemoryMb   JVM memory in use
 * @param maxMemoryMb    JVM maximum memory
 * @param uptimeSeconds  JVM uptime
 * @param onlinePlayers  players online
 * @param worlds         per-world counts
 */
public record ServerMetrics(OptionalDouble tps1m, OptionalDouble tps5m, OptionalDouble tps15m, OptionalDouble msptAverage,
                            long usedMemoryMb, long maxMemoryMb, long uptimeSeconds, int onlinePlayers,
                            List<WorldMetrics> worlds) {

    /** Counts for one world. A count the server could not provide is -1. */
    public record WorldMetrics(String name, int chunks, int entities, int tileEntities, int players) {
    }

    public ServerMetrics {
        worlds = List.copyOf(worlds);
    }

    /** Reads the current numbers. Main thread only (world counts are not thread-safe). */
    public static ServerMetrics read(Server server) {
        double[] tps = null;
        try {
            tps = server.getTPS();
        } catch (RuntimeException | LinkageError e) {
            // not provided by this server
        }
        OptionalDouble mspt = OptionalDouble.empty();
        try {
            mspt = OptionalDouble.of(server.getAverageTickTime());
        } catch (RuntimeException | LinkageError e) {
            // not provided by this server
        }
        Runtime runtime = Runtime.getRuntime();
        long used = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024);
        long max = runtime.maxMemory() / (1024 * 1024);
        long uptime = ManagementFactory.getRuntimeMXBean().getUptime() / 1000;
        List<WorldMetrics> worlds = new ArrayList<>();
        for (World world : server.getWorlds()) {
            worlds.add(new WorldMetrics(world.getName(), count(() -> world.getChunkCount()), count(() -> world.getEntityCount()),
                    count(() -> world.getTileEntityCount()), count(() -> world.getPlayerCount())));
        }
        return new ServerMetrics(at(tps, 0), at(tps, 1), at(tps, 2), mspt, used, max, uptime,
                server.getOnlinePlayers().size(), worlds);
    }

    private static OptionalDouble at(double[] values, int index) {
        return values != null && values.length > index ? OptionalDouble.of(values[index]) : OptionalDouble.empty();
    }

    private static int count(java.util.function.IntSupplier supplier) {
        try {
            return supplier.getAsInt();
        } catch (RuntimeException | LinkageError e) {
            return -1;
        }
    }
}
