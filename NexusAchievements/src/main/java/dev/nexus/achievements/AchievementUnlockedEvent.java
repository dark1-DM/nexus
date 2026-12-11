package dev.nexus.achievements;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** Fired on the main thread after a player unlocked an achievement (rewards are already given). */
public final class AchievementUnlockedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final Achievement achievement;

    public AchievementUnlockedEvent(Player player, Achievement achievement) {
        this.player = player;
        this.achievement = achievement;
    }

    public Player player() {
        return player;
    }

    public Achievement achievement() {
        return achievement;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
