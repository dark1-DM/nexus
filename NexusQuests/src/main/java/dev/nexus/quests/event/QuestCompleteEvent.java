package dev.nexus.quests.event;

import dev.nexus.quests.Quest;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** Fired when a player completes a quest (before the reward is claimed). */
public final class QuestCompleteEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Quest quest;

    public QuestCompleteEvent(Player player, Quest quest) {
        super(player);
        this.quest = quest;
    }

    public Quest getQuest() {
        return quest;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
