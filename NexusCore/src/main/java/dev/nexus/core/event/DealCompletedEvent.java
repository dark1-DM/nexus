package dev.nexus.core.event;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

import java.util.UUID;

/**
 * Fired (on the main thread) when two players finished a deal that moved value between them: a shop sale, a contract. Reputation
 * listens to it; plugins that complete deals fire it so nothing needs to know about Reputation.
 *
 * @since API 10
 */
public final class DealCompletedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final UUID seller;
    private final UUID buyer;
    private final String source;
    private final long cents;

    /** @param seller who delivered (shop owner, contract fulfiller), @param buyer who paid, @param source plugin id such as {@code playershops} */
    public DealCompletedEvent(UUID seller, UUID buyer, String source, long cents) {
        this.seller = seller;
        this.buyer = buyer;
        this.source = source;
        this.cents = cents;
    }

    public UUID seller() {
        return seller;
    }

    public UUID buyer() {
        return buyer;
    }

    public String source() {
        return source;
    }

    /** Value of the deal in cents (1/100 of a currency unit). */
    public long cents() {
        return cents;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
