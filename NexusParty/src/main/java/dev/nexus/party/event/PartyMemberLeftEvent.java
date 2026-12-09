package dev.nexus.party.event;

import dev.nexus.party.Party;

import java.util.UUID;

/** A player left a party (kicked and disconnected players count as left). */
public final class PartyMemberLeftEvent extends PartyEvent {
    private final UUID player;

    public PartyMemberLeftEvent(Party party, UUID player) {
        super(party);
        this.player = player;
    }

    public UUID player() {
        return player;
    }
}
