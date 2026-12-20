package dev.nexus.rewards.checklist;

import dev.nexus.core.checklist.ChecklistClaim;
import dev.nexus.core.checklist.ChecklistEntry;
import dev.nexus.core.checklist.ChecklistEntry.State;
import dev.nexus.core.checklist.ChecklistProvider;
import dev.nexus.rewards.NexusRewards;
import dev.nexus.rewards.PlayerRewards;
import dev.nexus.rewards.RewardConfig;
import dev.nexus.rewards.RewardKind;
import dev.nexus.rewards.RewardResult;
import dev.nexus.rewards.command.RewardCommands;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** The daily reward and the weekly rewards of NexusRewards itself. */
public final class RewardsProvider implements ChecklistProvider {

    private final NexusRewards plugin;

    public RewardsProvider(NexusRewards plugin) {
        this.plugin = plugin;
    }

    @Override
    public String id() {
        return "rewards";
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public List<ChecklistEntry> entries(Player player) {
        PlayerRewards d = plugin.rewards().data(player.getUniqueId());
        if (d == null) {
            return List.of();
        }
        List<ChecklistEntry> out = new ArrayList<>();
        var rewards = plugin.rewards();
        if (!plugin.rewardConfig().days().isEmpty() && plugin.nexus().permissions().has(player, "nexusrewards.daily")) {
            int streak = rewards.currentStreak(d);
            boolean ready = rewards.dailyReady(d);
            int day = rewards.currentDay(d);
            RewardConfig.Entry today = plugin.rewardConfig().days().get(day - 1);
            List<String> lore = new ArrayList<>(today.lore());
            lore.add("");
            lore.add(plugin.messages().text(ready ? "checklist.daily-ready" : "checklist.daily-done", "", player)
                    .replace("<next>", plugin.nexus().time().formatMillis(rewards.untilNextDaily(d)))
                    .replace("<streak>", String.valueOf(ready ? streak : d.streak())));
            out.add(new ChecklistEntry("daily", today.name(), today.icon(), ready ? State.READY : State.DONE, lore, 0));
        }
        for (RewardConfig.Entry e : plugin.rewardConfig().entries(RewardKind.WEEKLY)) {
            if (!rewards.hasRankPermission(player, e)) {
                continue;
            }
            boolean ready = rewards.periodicReady(d, RewardKind.WEEKLY, e);
            List<String> lore = new ArrayList<>(e.lore());
            lore.add("");
            lore.add(plugin.messages().text(ready ? "checklist.weekly-ready" : "checklist.weekly-done", "", player)
                    .replace("<next>", plugin.nexus().time().formatMillis(rewards.untilNextPeriod(RewardKind.WEEKLY))));
            out.add(new ChecklistEntry("weekly:" + e.id(), e.name(), e.icon() == null ? Material.BARREL : e.icon(),
                    ready ? State.READY : State.DONE, lore, e.rewards().money()));
        }
        return out;
    }

    @Override
    public ChecklistClaim claimAll(Player player) {
        PlayerRewards d = plugin.rewards().data(player.getUniqueId());
        if (d == null) {
            return ChecklistClaim.NOTHING;
        }
        int claimed = 0;
        double money = 0;
        if (!plugin.rewardConfig().days().isEmpty() && plugin.rewards().dailyReady(d)) {
            // The daily reward carries its own streak bonus, so it adds no money to the checklist bonus.
            RewardCommands.claimDaily(plugin, player);
            if (!plugin.rewards().dailyReady(d)) {
                claimed++;
            }
        }
        for (RewardConfig.Entry e : plugin.rewardConfig().entries(RewardKind.WEEKLY)) {
            if (!plugin.rewards().hasRankPermission(player, e) || !plugin.rewards().periodicReady(d, RewardKind.WEEKLY, e)) {
                continue;
            }
            RewardResult r = plugin.rewards().claimPeriodic(player, RewardKind.WEEKLY, e);
            RewardCommands.report(plugin, player, r, e);
            if (r == RewardResult.CLAIMED) {
                claimed++;
                money += e.rewards().money();
            }
        }
        return new ChecklistClaim(claimed, money);
    }
}
