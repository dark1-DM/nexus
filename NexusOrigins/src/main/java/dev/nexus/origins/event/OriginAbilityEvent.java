package dev.nexus.origins.event;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** Fired (main thread) before an origin ability runs; cancelling it stops the ability without a cooldown. */
public final class OriginAbilityEvent extends PlayerEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final String origin;
    private final String ability;
    private boolean cancelled;

    public OriginAbilityEvent(Player player, String origin, String ability) {
        super(player);
        this.origin = origin;
        this.ability = ability;
    }

    public String getOrigin() {
        return origin;
    }

    public String getAbility() {
        return ability;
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
