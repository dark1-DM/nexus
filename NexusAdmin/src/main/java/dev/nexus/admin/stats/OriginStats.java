package dev.nexus.admin.stats;

import dev.nexus.origins.NexusOrigins;

import java.util.Map;

/** Number of origins. */
public final class OriginStats implements StatSource {

    private final NexusOrigins origins;

    public OriginStats(org.bukkit.plugin.Plugin plugin) {
        this.origins = (NexusOrigins) plugin;
    }

    @Override
    public void collect(Map<String, String> out) {
        out.put("origins", String.valueOf(origins.catalog().size()));
    }
}
