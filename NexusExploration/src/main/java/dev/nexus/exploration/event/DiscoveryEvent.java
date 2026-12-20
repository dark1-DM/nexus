package dev.nexus.exploration.event;

import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** A player found something for the first time. The key looks like {@code biome:plains} or {@code structure:old_shrine}. */
public final class DiscoveryEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Player player;
    private final String key;
    private final String category;

    public DiscoveryEvent(Player player, String key, String category) {
        this.player = player;
        this.key = key;
        this.category = category;
    }

    public Player player() {
        return player;
    }

    public String key() {
        return key;
    }

    public String category() {
        return category;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
