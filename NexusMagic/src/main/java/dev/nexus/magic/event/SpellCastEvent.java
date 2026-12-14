package dev.nexus.magic.event;

import dev.nexus.magic.SpellDef;
import org.bukkit.entity.Player;
import org.bukkit.event.Cancellable;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/** Fired before a spell runs and before any mana is taken. Cancelling it stops the cast without cost or cooldown. */
public final class SpellCastEvent extends PlayerEvent implements Cancellable {

    private static final HandlerList HANDLERS = new HandlerList();
    private final SpellDef spell;
    private final boolean scroll;
    private boolean cancelled;

    public SpellCastEvent(Player player, SpellDef spell, boolean scroll) {
        super(player);
        this.spell = spell;
        this.scroll = scroll;
    }

    public SpellDef spell() {
        return spell;
    }

    /** True when the cast comes from a scroll (no mana, no need to know the spell). */
    public boolean fromScroll() {
        return scroll;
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
