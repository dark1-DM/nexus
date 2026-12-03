package dev.nexus.crates.event;

import dev.nexus.crates.Crate;
import dev.nexus.crates.CrateReward;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** Fired on the main thread right after a player was given a crate prize (also for prizes recovered after a crash). */
public final class CrateWinEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Crate crate;
    private final CrateReward reward;
    private final double chance;

    public CrateWinEvent(Player player, Crate crate, CrateReward reward, double chance) {
        super(player);
        this.crate = crate;
        this.reward = reward;
        this.chance = chance;
    }

    public Crate getCrate() {
        return crate;
    }

    public CrateReward getReward() {
        return reward;
    }

    /** The prize's chance in percent (0-100). */
    public double getChance() {
        return chance;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
