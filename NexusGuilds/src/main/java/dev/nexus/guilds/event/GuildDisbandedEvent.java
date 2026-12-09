package dev.nexus.guilds.event;

import dev.nexus.guilds.Guild;

/** A guild was disbanded. */
public final class GuildDisbandedEvent extends GuildEvent {
    public GuildDisbandedEvent(Guild guild) {
        super(guild);
    }
}
