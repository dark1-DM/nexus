package dev.nexus.guilds.event;

import dev.nexus.guilds.Guild;
import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;
import org.jetbrains.annotations.NotNull;

/** Base of the guild events other plugins can listen to. All fire on the main thread after the change happened. */
public abstract class GuildEvent extends Event {

    private static final HandlerList HANDLERS = new HandlerList();
    private final Guild guild;

    protected GuildEvent(Guild guild) {
        this.guild = guild;
    }

    public Guild guild() {
        return guild;
    }

    @Override
    public @NotNull HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
