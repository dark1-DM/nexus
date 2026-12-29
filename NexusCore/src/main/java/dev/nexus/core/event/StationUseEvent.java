package dev.nexus.core.event;

import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/**
 * Fired (on the main thread) before a player uses a plugin station, such as a brewing cauldron or a kitchen board: adding
 * to it, emptying it or taking what it made. Protection plugins cancel it where the player may not open containers. The
 * click event alone cannot say this: stations sit on blocks that are not containers, and sneaking with an item is allowed
 * through there.
 *
 * @since API 10
 */
public final class StationUseEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final Block block;
    private boolean cancelled;

    public StationUseEvent(Player player, Block block) {
        this.player = player;
        this.block = block;
    }

    public Player player() {
        return player;
    }

    public Block block() {
        return block;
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
