package dev.nexus.items.event;

import dev.nexus.items.CustomItem;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;

/**
 * Fired when a stack was rebuilt from a changed item definition. Data other plugins keep in the stack's persistent
 * data is copied over already; plugins that draw lore or attribute modifiers from that data redraw them on
 * {@link #getResult()} (the stack that will be handed back to the player).
 */
public final class ItemRefreshedEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final CustomItem item;
    private final ItemStack result;

    public ItemRefreshedEvent(CustomItem item, ItemStack result) {
        this.item = item;
        this.result = result;
    }

    public CustomItem getItem() {
        return item;
    }

    /** The refreshed stack; change it in place. */
    public ItemStack getResult() {
        return result;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
