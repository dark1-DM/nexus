package dev.nexus.network;

import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;
import org.jetbrains.annotations.NotNull;

/** Fired on the main thread after a player joined this server by a NexusNetwork transfer. */
public final class TransferArrivedEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();
    private final String from;

    public TransferArrivedEvent(Player player, String from) {
        super(player);
        this.from = from;
    }

    /** Id of the server the player came from. */
    public String from() {
        return from;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
