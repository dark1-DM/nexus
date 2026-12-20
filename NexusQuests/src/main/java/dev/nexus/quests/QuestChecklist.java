package dev.nexus.quests;

import dev.nexus.core.checklist.ChecklistClaim;
import dev.nexus.core.checklist.ChecklistEntry;
import dev.nexus.core.checklist.ChecklistProvider;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/** Daily and weekly quests in the daily checklist: finished ones are claimed with the checklist's button. */
final class QuestChecklist implements ChecklistProvider {

    private final NexusQuests plugin;

    QuestChecklist(NexusQuests plugin) {
        this.plugin = plugin;
    }

    @Override
    public String id() {
        return "quests";
    }

    @Override
    public int order() {
        return 20;
    }

    private static final QuestCategory[] CATEGORIES = {QuestCategory.DAILY, QuestCategory.WEEKLY};

    @Override
    public List<ChecklistEntry> entries(Player player) {
        QuestService quests = plugin.quests();
        PlayerQuests d = quests.data(player.getUniqueId());
        List<ChecklistEntry> out = new ArrayList<>();
        if (d == null) {
            return out;
        }
        for (QuestCategory c : CATEGORIES) {
            for (Quest q : quests.active(player, c)) {
                QuestProgress p = quests.progress(d, q);
                ChecklistEntry.State state = p.isClaimed() ? ChecklistEntry.State.DONE
                        : p.isCompleted() ? ChecklistEntry.State.READY : ChecklistEntry.State.WAITING;
                String when = c == QuestCategory.DAILY ? "Daily" : "Weekly";
                List<String> lore = new ArrayList<>();
                lore.add("<gray>" + when + " quest");
                if (state == ChecklistEntry.State.WAITING) {
                    lore.add("<gray>Not finished yet.");
                }
                out.add(new ChecklistEntry(q.id(), q.name(), q.icon(), state, lore, q.rewards().money()));
            }
        }
        return out;
    }

    @Override
    public ChecklistClaim claimAll(Player player) {
        QuestService quests = plugin.quests();
        PlayerQuests d = quests.data(player.getUniqueId());
        if (d == null) {
            return ChecklistClaim.NOTHING;
        }
        ChecklistClaim total = ChecklistClaim.NOTHING;
        for (QuestCategory c : CATEGORIES) {
            for (Quest q : new ArrayList<>(quests.active(player, c))) {
                QuestProgress p = quests.progress(d, q);
                if (!p.isCompleted() || p.isClaimed() || q.turnInAtNpc()) {
                    continue;
                }
                if (quests.claim(player, q, true) == QuestResult.CLAIMED) {
                    total = total.plus(new ChecklistClaim(1, q.rewards().money()));
                }
            }
        }
        return total;
    }
}
