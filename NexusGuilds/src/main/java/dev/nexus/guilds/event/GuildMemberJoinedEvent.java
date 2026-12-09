package dev.nexus.guilds.event;

import dev.nexus.guilds.Guild;

import java.util.UUID;

/** A player joined a guild (kicked players count as left). */
public final class GuildMemberJoinedEvent extends GuildEvent {
    private final UUID player;

    public GuildMemberJoinedEvent(Guild guild, UUID player) {
        super(guild);
        this.player = player;
    }

    public UUID player() {
        return player;
    }
}
