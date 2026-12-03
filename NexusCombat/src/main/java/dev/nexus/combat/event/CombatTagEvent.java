package dev.nexus.combat.event;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/** A player is about to be combat-tagged (or re-tagged). Cancel to skip the tag. */
public final class CombatTagEvent extends PlayerEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Player opponent;
    private final boolean newTag;
    private int seconds;
    private boolean cancelled;

    public CombatTagEvent(Player player, Player opponent, boolean newTag, int seconds) {
        super(player);
        this.opponent = opponent;
        this.newTag = newTag;
        this.seconds = seconds;
    }

    /** The other player, or null for monsters and admin tags. */
    public @Nullable Player opponent() {
        return opponent;
    }

    /** True when the player wasn't tagged before. */
    public boolean isNewTag() {
        return newTag;
    }

    public int seconds() {
        return seconds;
    }

    public void setSeconds(int seconds) {
        this.seconds = Math.max(1, seconds);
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
