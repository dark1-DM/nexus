package dev.nexus.leaderboards;

import dev.nexus.holograms.HologramService;
import dev.nexus.holograms.Line;
import org.bukkit.Location;

/** Builds a hologram that shows a ranking through placeholders. Only used when NexusHolograms is running. */
public final class HologramBoards {

    private HologramBoards() {
    }

    /** Creates the hologram {@code name} at {@code at}; false when it exists, NexusHolograms is not running or the name is bad. */
    public static boolean create(NexusLeaderboards plugin, Metric metric, String name, Location at) {
        HologramService holograms = plugin.getServer().getServicesManager().load(HologramService.class);
        return holograms != null && build(plugin, holograms, metric, name, at) == HologramService.Result.OK;
    }

    private static HologramService.Result build(NexusLeaderboards plugin, HologramService holograms, Metric metric, String name, Location at) {
        int size = Math.min(plugin.boards().size(metric), 15);
        String title = plugin.settingsFile().getString("hologram.title", "<gradient:#7F5AF0:#4F8CFF><bold>TOP <metric></bold></gradient>")
                .replace("<metric>", plugin.boards().displayName(metric).toUpperCase(java.util.Locale.ROOT));
        String lineFormat = plugin.settingsFile().getString("hologram.line",
                "<#FFB84D>#<rank> <white>%nexus_lb_<metric>_<rank>_name% <dark_gray>- <gray>%nexus_lb_<metric>_<rank>_value%");
        HologramService.Result r = holograms.create(name, at, title);
        if (r != HologramService.Result.OK) {
            return r;
        }
        for (int i = 1; i <= size; i++) {
            holograms.addLine(name, Line.text(lineFormat.replace("<rank>", String.valueOf(i)).replace("<metric>", metric.id())));
        }
        holograms.setInterval(name, plugin.settingsFile().getInt("hologram.interval-ticks", 100));
        return HologramService.Result.OK;
    }
}
