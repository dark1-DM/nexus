package dev.nexus.graves;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;

import java.util.List;

/** Fired before a death turns into a grave. Cancelling it leaves the death to the server (items drop as usual). */
public final class GraveCreateEvent extends Event implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Player owner;
    private final Location location;
    private final List<ItemStack> items;
    private boolean cancelled;

    public GraveCreateEvent(Player owner, Location location, List<ItemStack> items) {
        this.owner = owner;
        this.location = location;
        this.items = items;
    }

    public Player owner() {
        return owner;
    }

    public Location location() {
        return location;
    }

    /** The items that will go into the grave; listeners may remove stacks they handle themselves. */
    public List<ItemStack> items() {
        return items;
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
