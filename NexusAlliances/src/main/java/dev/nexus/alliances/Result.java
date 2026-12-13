package dev.nexus.alliances;

/** Outcome of a diplomacy action; {@link #key()} is the message key. */
public enum Result {
    REQUEST_SENT("done.request-sent"),
    ALLIED("done.allied"),
    ALLIANCE_ENDED("done.alliance-ended"),
    WAR_DECLARED("done.war"),
    TRUCE_OFFERED("done.truce-offered"),
    TRUCE_SIGNED("done.truce"),
    DENIED("done.denied"),
    NO_PERMISSION("error.no-permission"),
    SAME_ORG("error.same-org"),
    NOT_NEUTRAL("error.not-neutral"),
    ALREADY_ALLIED("error.already-allied"),
    NOT_ALLIED("error.not-allied"),
    NOT_AT_WAR("error.not-at-war"),
    UNDER_TRUCE("error.under-truce"),
    ALREADY_AT_WAR("error.already-at-war"),
    TOO_MANY_ALLIES("error.too-many-allies"),
    ALREADY_SENT("error.already-sent"),
    NO_REQUEST("error.no-request"),
    WAR_COOLDOWN("error.war-cooldown"),
    UNKNOWN("error.unknown-org");

    private final String key;

    Result(String key) {
        this.key = key;
    }

    public String key() {
        return key;
    }

    public boolean ok() {
        return key.startsWith("done.");
    }
}
