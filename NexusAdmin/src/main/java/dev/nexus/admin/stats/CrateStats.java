package dev.nexus.admin.stats;

import dev.nexus.crates.NexusCrates;

import java.util.Map;

/** Number of crates. */
public final class CrateStats implements StatSource {

    private final NexusCrates crates;

    public CrateStats(org.bukkit.plugin.Plugin plugin) {
        this.crates = (NexusCrates) plugin;
    }

    @Override
    public void collect(Map<String, String> out) {
        out.put("crates", String.valueOf(crates.catalog().all().size()));
    }
}
