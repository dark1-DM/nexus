package dev.nexus.origins.event;

import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** Fired (main thread) after a player reached a new origin level and its rewards were given. */
public final class OriginLevelUpEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();
    private final String origin;
    private final int level;

    public OriginLevelUpEvent(Player player, String origin, int level) {
        super(player);
        this.origin = origin;
        this.level = level;
    }

    public String getOrigin() {
        return origin;
    }

    public int getLevel() {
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
