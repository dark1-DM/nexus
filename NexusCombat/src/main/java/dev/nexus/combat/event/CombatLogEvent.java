package dev.nexus.combat.event;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;
import org.jetbrains.annotations.NotNull;

/** A tagged player logged out and is about to be punished. Cancel to let them go. */
public final class CombatLogEvent extends PlayerEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final String opponent;
    private final boolean kicked;
    private boolean cancelled;

    public CombatLogEvent(Player player, String opponent, boolean kicked) {
        super(player);
        this.opponent = opponent;
        this.kicked = kicked;
    }

    /** The last opponent's name, or "?" when unknown. */
    public String opponent() {
        return opponent;
    }

    public boolean wasKicked() {
        return kicked;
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
