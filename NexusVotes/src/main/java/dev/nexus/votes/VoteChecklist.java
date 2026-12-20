package dev.nexus.votes;

import dev.nexus.core.checklist.ChecklistClaim;
import dev.nexus.core.checklist.ChecklistEntry;
import dev.nexus.core.checklist.ChecklistProvider;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.List;

/**
 * Shows today's vote in the daily checklist. Votes pay out the moment the voting site reports them, so there is nothing to
 * claim here: the entry is waiting until the player has voted and done afterwards.
 */
final class VoteChecklist implements ChecklistProvider {

    private final NexusVotes plugin;

    VoteChecklist(NexusVotes plugin) {
        this.plugin = plugin;
    }

    @Override
    public String id() {
        return "votes";
    }

    @Override
    public int order() {
        return 30;
    }

    @Override
    public List<ChecklistEntry> entries(Player player) {
        VoteService votes = plugin.service();
        if (votes.settings().sites().isEmpty()) {
            return List.of();
        }
        int streak = votes.streak(player.getUniqueId());
        if (votes.votedToday(player.getUniqueId())) {
            return List.of(new ChecklistEntry("vote", "<#4F8CFF>Vote today", Material.NETHER_STAR, ChecklistEntry.State.DONE,
                    List.of("<gray>You voted today.", "<gray>Vote streak: <white>" + streak + " days"), 0));
        }
        return List.of(new ChecklistEntry("vote", "<#4F8CFF>Vote today", Material.NETHER_STAR, ChecklistEntry.State.WAITING,
                List.of("<gray>Vote on any site: the reward is paid at once.", "<gray>Vote streak: <white>" + streak + " days",
                        "<gray>Use <white>/vote</white> for the links."), 0));
    }

    @Override
    public ChecklistClaim claimAll(Player player) {
        return ChecklistClaim.NOTHING;
    }
}
