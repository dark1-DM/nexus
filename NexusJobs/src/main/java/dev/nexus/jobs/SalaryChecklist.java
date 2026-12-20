package dev.nexus.jobs;

import dev.nexus.core.checklist.ChecklistClaim;
import dev.nexus.core.checklist.ChecklistEntry;
import dev.nexus.core.checklist.ChecklistProvider;
import dev.nexus.core.api.NexusAPI;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.List;

/** Shows the salary that is waiting to be claimed in the daily checklist and pays it out with the claim button. */
final class SalaryChecklist implements ChecklistProvider {

    private final NexusJobs plugin;

    SalaryChecklist(NexusJobs plugin) {
        this.plugin = plugin;
    }

    @Override
    public String id() {
        return "jobs";
    }

    @Override
    public int order() {
        return 40;
    }

    @Override
    public List<ChecklistEntry> entries(Player player) {
        JobService jobs = plugin.jobs();
        if (!jobs.salaryOnClaim() || !plugin.nexus().economy().isAvailable() || !jobs.isLoaded(player.getUniqueId())) {
            return List.of();
        }
        double stored = jobs.storedSalary(player.getUniqueId());
        NexusAPI nexus = plugin.nexus();
        if (stored > 0) {
            return List.of(new ChecklistEntry("salary", "<#4F8CFF>Job salary", Material.GOLD_INGOT, ChecklistEntry.State.READY,
                    List.of("<gray>Waiting: <white>" + nexus.economy().format(stored)), stored));
        }
        return List.of(new ChecklistEntry("salary", "<#4F8CFF>Job salary", Material.GOLD_INGOT, ChecklistEntry.State.WAITING,
                List.of("<gray>Nothing waiting yet.", "<gray>Salary builds up while you work in a job."), 0));
    }

    @Override
    public ChecklistClaim claimAll(Player player) {
        double paid = plugin.jobs().claimSalary(player, false);
        return paid > 0 ? new ChecklistClaim(1, paid) : ChecklistClaim.NOTHING;
    }
}
