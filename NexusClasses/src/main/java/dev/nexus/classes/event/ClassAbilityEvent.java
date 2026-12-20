package dev.nexus.classes.event;

import dev.nexus.classes.ClassDef;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** Fired before a class ability runs. Cancelling it stops the cast without starting a cooldown. */
public final class ClassAbilityEvent extends PlayerEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final ClassDef def;
    private final ClassDef.AbilityDef ability;
    private boolean cancelled;

    public ClassAbilityEvent(Player player, ClassDef def, ClassDef.AbilityDef ability) {
        super(player);
        this.def = def;
        this.ability = ability;
    }

    public ClassDef classDef() {
        return def;
    }

    public ClassDef.AbilityDef ability() {
        return ability;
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
