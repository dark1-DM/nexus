package dev.nexus.items.event;

import dev.nexus.items.CustomItem;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** Fired before a custom item's ability runs. Cancelling it stops the ability (no cooldown starts). */
public final class ItemAbilityEvent extends PlayerEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final CustomItem item;
    private final CustomItem.ItemAbility ability;
    private final LivingEntity target;
    private boolean cancelled;

    public ItemAbilityEvent(Player player, CustomItem item, CustomItem.ItemAbility ability, LivingEntity target) {
        super(player);
        this.item = item;
        this.ability = ability;
        this.target = target;
    }

    public CustomItem getItem() {
        return item;
    }

    public CustomItem.ItemAbility getAbility() {
        return ability;
    }

    /** The hit, killed-by or looked-at entity, or null. */
    public LivingEntity getTarget() {
        return target;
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
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
