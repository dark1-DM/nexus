package dev.nexus.discord.hook;

import dev.nexus.discord.NexusDiscord;
import dev.nexus.discord.Text;
import dev.nexus.quests.Quest;
import dev.nexus.quests.event.QuestCompleteEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.util.List;

/** NexusQuests completions. Only loaded when NexusQuests is enabled. */
public final class QuestHook implements Listener {

    private final NexusDiscord plugin;

    public QuestHook(NexusDiscord plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onComplete(QuestCompleteEvent event) {
        Quest q = event.getQuest();
        List<String> types = plugin.settingsFile().getStringList("events.quest-complete.types");
        if (!types.isEmpty() && types.stream().noneMatch(t -> t.equalsIgnoreCase(q.category().id())
                || (t.equalsIgnoreCase("side") && q.category().id().equals("permanent")))) {
            return;
        }
        var p = event.getPlayer();
        plugin.discord().post("quest-complete", plugin.discord().base().put("player", p.getName())
                .raw("avatar", plugin.discord().avatar(p)).put("quest", Text.mini(q.name()))
                .raw("quest_id", q.id()).raw("type", q.category().id()));
    }
}
