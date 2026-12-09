package dev.nexus.party.event;

import dev.nexus.party.Party;

/** A party was disbanded. */
public final class PartyDisbandedEvent extends PartyEvent {
    public PartyDisbandedEvent(Party party) {
        super(party);
    }
}
