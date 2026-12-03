package dev.nexus.cosmetics.event;

import dev.nexus.cosmetics.Cosmetic;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.UUID;

/** Fired on the main thread after a cosmetic was stored as unlocked (bought, given by staff or by a reward). */
public final class CosmeticUnlockEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final UUID player;
    private final Cosmetic cosmetic;
    private final String source;

    public CosmeticUnlockEvent(UUID player, Cosmetic cosmetic, String source) {
        this.player = player;
        this.cosmetic = cosmetic;
        this.source = source;
    }

    public UUID getPlayerId() {
        return player;
    }

    public Cosmetic getCosmetic() {
        return cosmetic;
    }

    /** {@code purchase} or {@code admin}. */
    public String getSource() {
        return source;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
