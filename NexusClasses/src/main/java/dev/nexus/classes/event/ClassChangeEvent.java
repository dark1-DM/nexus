package dev.nexus.classes.event;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** Fired before a player takes a class. Cancelling it keeps the old class and nothing is charged. */
public final class ClassChangeEvent extends PlayerEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final String from;
    private final String to;
    private boolean cancelled;

    public ClassChangeEvent(Player player, String from, String to) {
        super(player);
        this.from = from;
        this.to = to;
    }

    /** The class id the player had, or null. */
    public String from() {
        return from;
    }

    public String to() {
        return to;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = cancel;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
