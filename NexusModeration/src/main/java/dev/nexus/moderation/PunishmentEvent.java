package dev.nexus.moderation;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** Fired on the main thread after a punishment was stored (and for lifts, with {@code lifted() == true}). */
public final class PunishmentEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final Punishment punishment;
    private final boolean lifted;

    public PunishmentEvent(Punishment punishment, boolean lifted) {
        this.punishment = punishment;
        this.lifted = lifted;
    }

    public Punishment punishment() {
        return punishment;
    }

    public boolean lifted() {
        return lifted;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
