package dev.nexus.jobs.event;

import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** Fired (main thread) after a player reached a new level in a job and its rewards were given. */
public final class JobLevelUpEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();
    private final String job;
    private final int level;

    public JobLevelUpEvent(Player player, String job, int level) {
        super(player);
        this.job = job;
        this.level = level;
    }

    public String getJob() {
        return job;
    }

    public int getLevel() {
        return level;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
