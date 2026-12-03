package dev.nexus.core.event;

import dev.nexus.core.teleport.TeleportRequest;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * Fired on the main thread right before a Nexus teleport (after any warm-up). Cancel it to stop the teleport,
 * or change the destination with {@link #setDestination(Location)}.
 */
public final class NexusTeleportEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final TeleportRequest request;
    private Location destination;
    private boolean cancelled;

    public NexusTeleportEvent(Player player, Location destination, TeleportRequest request) {
        this.player = player;
        this.destination = destination;
        this.request = request;
    }

    public Player getPlayer() {
        return player;
    }

    public Location getDestination() {
        return destination;
    }

    public void setDestination(Location destination) {
        this.destination = destination;
    }

    public TeleportRequest getRequest() {
        return request;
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
