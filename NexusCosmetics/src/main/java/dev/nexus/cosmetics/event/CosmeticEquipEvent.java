package dev.nexus.cosmetics.event;

import dev.nexus.cosmetics.Cosmetic;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** Fired before a player puts on a cosmetic (menu, command or admin). Cancel it to refuse. */
public final class CosmeticEquipEvent extends PlayerEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Cosmetic cosmetic;
    private boolean cancelled;

    public CosmeticEquipEvent(Player player, Cosmetic cosmetic) {
        super(player);
        this.cosmetic = cosmetic;
    }

    public Cosmetic getCosmetic() {
        return cosmetic;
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
