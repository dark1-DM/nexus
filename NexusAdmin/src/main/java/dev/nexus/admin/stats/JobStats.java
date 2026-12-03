package dev.nexus.admin.stats;

import dev.nexus.jobs.NexusJobs;

import java.util.Map;

/** Number of jobs. */
public final class JobStats implements StatSource {

    private final NexusJobs jobs;

    public JobStats(org.bukkit.plugin.Plugin plugin) {
        this.jobs = (NexusJobs) plugin;
    }

    @Override
    public void collect(Map<String, String> out) {
        out.put("jobs", String.valueOf(jobs.catalog().size()));
    }
}
