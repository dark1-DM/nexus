package dev.nexus.origins.event;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/**
 * Fired (main thread) before a player picks or switches origin. {@code from} is null for a first pick. Changes made
 * by admins ({@link Reason#ADMIN}) can't be cancelled.
 */
public final class OriginChangeEvent extends PlayerEvent implements Cancellable {

    public enum Reason { PICK, SWITCH, ADMIN }

    private static final HandlerList HANDLERS = new HandlerList();
    private final String from;
    private final String to;
    private final Reason reason;
    private boolean cancelled;

    public OriginChangeEvent(Player player, String from, String to, Reason reason) {
        super(player);
        this.from = from;
        this.to = to;
        this.reason = reason;
    }

    public String getFrom() {
        return from;
    }

    public String getTo() {
        return to;
    }

    public Reason getReason() {
        return reason;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = reason != Reason.ADMIN && cancel;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
