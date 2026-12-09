package dev.nexus.party.event;

import dev.nexus.party.Party;

import java.util.UUID;

/** A player joined a party (kicked and disconnected players count as left). */
public final class PartyMemberJoinedEvent extends PartyEvent {
    private final UUID player;

    public PartyMemberJoinedEvent(Party party, UUID player) {
        super(party);
        this.player = player;
    }

    public UUID player() {
        return player;
    }
}
