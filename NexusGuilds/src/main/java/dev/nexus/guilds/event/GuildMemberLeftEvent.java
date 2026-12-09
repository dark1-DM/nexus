package dev.nexus.guilds.event;

import dev.nexus.guilds.Guild;

import java.util.UUID;

/** A player left a guild (kicked players count as left). */
public final class GuildMemberLeftEvent extends GuildEvent {
    private final UUID player;

    public GuildMemberLeftEvent(Guild guild, UUID player) {
        super(guild);
        this.player = player;
    }

    public UUID player() {
        return player;
    }
}
