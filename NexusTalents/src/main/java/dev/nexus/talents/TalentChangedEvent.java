package dev.nexus.talents;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** A player spent a point ({@code rank} is the new rank) or lost a tree to a respec ({@code rank} 0, {@code node} null). Fired on the main thread. */
public final class TalentChangedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player player;
    private final String tree;
    private final String node;
    private final int rank;

    public TalentChangedEvent(Player player, String tree, String node, int rank) {
        this.player = player;
        this.tree = tree;
        this.node = node;
        this.rank = rank;
    }

    public Player player() {
        return player;
    }

    public String tree() {
        return tree;
    }

    public String node() {
        return node;
    }

    public int rank() {
        return rank;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
