package dev.nexus.trade.event;

import dev.nexus.trade.TradeSession;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** Fired after a trade finished and everything was handed over. */
public final class TradeCompleteEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final TradeSession session;

    public TradeCompleteEvent(TradeSession session) {
        this.session = session;
    }

    public TradeSession session() {
        return session;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
