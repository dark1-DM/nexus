package dev.nexus.admin.stats;

import dev.nexus.kits.NexusKits;

import java.util.Map;

/** Number of kits. */
public final class KitStats implements StatSource {

    private final NexusKits kits;

    public KitStats(org.bukkit.plugin.Plugin plugin) {
        this.kits = (NexusKits) plugin;
    }

    @Override
    public void collect(Map<String, String> out) {
        out.put("kits", String.valueOf(kits.catalog().all().size()));
    }
}
