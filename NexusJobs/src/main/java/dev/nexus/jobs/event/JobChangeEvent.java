package dev.nexus.jobs.event;

import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/**
 * Fired (main thread) before a player joins or leaves a job. Cancelling it stops the change; admin commands
 * ({@code forced}) can't be cancelled.
 */
public final class JobChangeEvent extends PlayerEvent implements Cancellable {

    public enum Change { JOIN, LEAVE }

    private static final HandlerList HANDLERS = new HandlerList();
    private final String job;
    private final Change change;
    private final boolean forced;
    private boolean cancelled;

    public JobChangeEvent(Player player, String job, Change change, boolean forced) {
        super(player);
        this.job = job;
        this.change = change;
        this.forced = forced;
    }

    public String getJob() {
        return job;
    }

    public Change getChange() {
        return change;
    }

    public boolean isForced() {
        return forced;
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setCancelled(boolean cancel) {
        this.cancelled = !forced && cancel;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
