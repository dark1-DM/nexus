package dev.nexus.party;

/** Outcome of a party action; {@link #messageKey()} is the key in messages.yml sent to the player. */
public enum PartyResult {
    OK("party.ok"),
    ALREADY_IN_PARTY("error.already-in-party"),
    TARGET_IN_PARTY("error.target-in-party"),
    NOT_IN_PARTY("error.not-in-party"),
    NOT_LEADER("error.not-leader"),
    INVALID_NAME("error.invalid-name"),
    PARTY_FULL("error.party-full"),
    NO_INVITE("error.no-invite"),
    ALREADY_INVITED("error.already-invited"),
    SELF("error.self"),
    TARGET_OFFLINE("error.target-offline"),
    INVITES_OFF("error.invites-off"),
    NOT_OPEN("error.not-open"),
    NOT_FOUND("error.party-not-found"),
    NOT_MEMBER("error.not-member"),
    FRIENDLY_FIRE_LOCKED("error.friendly-fire-locked"),
    CANCELLED("error.cancelled"),
    DISABLED("error.disabled");

    private final String messageKey;

    PartyResult(String messageKey) {
        this.messageKey = messageKey;
    }

    public String messageKey() {
        return messageKey;
    }

    public boolean success() {
        return this == OK;
    }
}
