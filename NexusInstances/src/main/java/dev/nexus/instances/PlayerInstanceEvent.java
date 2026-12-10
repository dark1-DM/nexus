package dev.nexus.instances;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** A player entered or left an instance through the manager. */
public final class PlayerInstanceEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final Player player;
    private final Instance instance;
    private final boolean entering;

    public PlayerInstanceEvent(Player player, Instance instance, boolean entering) {
        this.player = player;
        this.instance = instance;
        this.entering = entering;
    }

    public Player player() {
        return player;
    }

    public Instance instance() {
        return instance;
    }

    public boolean entering() {
        return entering;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
