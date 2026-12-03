package dev.nexus.admin.stats;

import dev.nexus.quests.NexusQuests;
import dev.nexus.quests.Quest;
import dev.nexus.quests.QuestCategory;

import java.util.EnumMap;
import java.util.Map;

/** Number of quests, in total and per type. */
public final class QuestStats implements StatSource {

    private final NexusQuests quests;

    public QuestStats(org.bukkit.plugin.Plugin plugin) {
        this.quests = (NexusQuests) plugin;
    }

    @Override
    public void collect(Map<String, String> out) {
        Map<QuestCategory, Integer> per = new EnumMap<>(QuestCategory.class);
        int total = 0;
        for (Quest q : quests.catalog().all()) {
            per.merge(q.category(), 1, Integer::sum);
            total++;
        }
        out.put("quests", String.valueOf(total));
        for (QuestCategory c : QuestCategory.values()) {
            out.put("quests_" + c.id(), String.valueOf(per.getOrDefault(c, 0)));
        }
    }
}
