package dev.nexus.combat.event;

import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;
import org.jetbrains.annotations.NotNull;

/** A player's combat tag ended. */
public final class CombatUntagEvent extends PlayerEvent {

    /** Why the tag ended. */
    public enum Reason { EXPIRED, DEATH, LOGOUT, ADMIN, PLUGIN }

    private static final HandlerList HANDLERS = new HandlerList();
    private final Reason reason;

    public CombatUntagEvent(Player player, Reason reason) {
        super(player);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
