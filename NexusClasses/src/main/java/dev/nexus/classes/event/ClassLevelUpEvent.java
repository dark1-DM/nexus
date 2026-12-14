package dev.nexus.classes.event;

import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** Fired after a class level was gained. */
public final class ClassLevelUpEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();
    private final String classId;
    private final int level;

    public ClassLevelUpEvent(Player player, String classId, int level) {
        super(player);
        this.classId = classId;
        this.level = level;
    }

    public String classId() {
        return classId;
    }

    public int level() {
        return level;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
