package dev.nexus.core.event;

import dev.nexus.core.player.NexusPlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * Fired on the main thread once a joining player's Nexus profile is ready.
 * {@link #isFirstJoin()} is true the first time a player ever joins the server.
 */
public final class NexusPlayerLoadedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final NexusPlayer profile;

    public NexusPlayerLoadedEvent(Player player, NexusPlayer profile) {
        this.player = player;
        this.profile = profile;
    }

    public Player getPlayer() {
        return player;
    }

    public NexusPlayer getProfile() {
        return profile;
    }

    public boolean isFirstJoin() {
        return profile.isNewPlayer();
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
