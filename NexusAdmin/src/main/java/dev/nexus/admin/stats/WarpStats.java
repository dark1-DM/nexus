package dev.nexus.admin.stats;

import dev.nexus.warps.NexusWarps;
import dev.nexus.warps.Warp;

import java.util.List;
import java.util.Map;

/** Number of warps and server warps. */
public final class WarpStats implements StatSource {

    private final NexusWarps warps;

    public WarpStats(org.bukkit.plugin.Plugin plugin) {
        this.warps = (NexusWarps) plugin;
    }

    @Override
    public void collect(Map<String, String> out) {
        List<Warp> all = warps.warps().all();
        out.put("warps", String.valueOf(all.size()));
        out.put("server_warps", String.valueOf(all.stream().filter(Warp::isServerWarp).count()));
    }
}
