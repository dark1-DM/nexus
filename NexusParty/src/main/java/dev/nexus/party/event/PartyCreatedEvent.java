package dev.nexus.party.event;

import dev.nexus.party.Party;

/** A party was created. */
public final class PartyCreatedEvent extends PartyEvent {
    public PartyCreatedEvent(Party party) {
        super(party);
    }
}
