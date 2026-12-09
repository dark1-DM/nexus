package dev.nexus.trade.event;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** Fired when a trade is about to start. Cancel it to stop the trade (for example during combat). */
public final class TradeStartEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Player requester;
    private final Player target;
    private boolean cancelled;

    public TradeStartEvent(Player requester, Player target) {
        this.requester = requester;
        this.target = target;
    }

    public Player requester() {
        return requester;
    }

    public Player target() {
        return target;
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
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
