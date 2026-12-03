package dev.nexus.cosmetics.hook;

import dev.nexus.cosmetics.NexusCosmetics;
import dev.nexus.quests.event.QuestCompleteEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/** Victory effect when a NexusQuests quest is completed. Only loaded when NexusQuests is enabled. */
public final class QuestHook implements Listener {

    private final NexusCosmetics plugin;

    public QuestHook(NexusCosmetics plugin) {
        this.plugin = plugin;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onComplete(QuestCompleteEvent event) {
        if (plugin.settingsFile().getBoolean("victory.triggers.quest-complete", true)) {
            plugin.cosmetics().victory(event.getPlayer(), false);
        }
    }
}
