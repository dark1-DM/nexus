package dev.nexus.guilds.event;

import dev.nexus.guilds.Guild;

/** A guild was created. */
public final class GuildCreatedEvent extends GuildEvent {
    public GuildCreatedEvent(Guild guild) {
        super(guild);
    }
}
