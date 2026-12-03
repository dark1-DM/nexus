package dev.nexus.kits;

/** Outcome of claiming a kit; each maps to a message key in messages.yml. */
public enum KitResult {
    CLAIMED("kit.claimed"),
    UNKNOWN_KIT("error.unknown-kit"),
    NO_PERMISSION("error.no-permission"),
    COOLDOWN("error.cooldown"),
    NOT_STARTED("error.not-started"),
    ENDED("error.ended"),
    ALREADY_CLAIMED("error.one-time"),
    NO_SPACE("error.no-space"),
    NOT_ENOUGH_MONEY("error.not-enough-money"),
    ECONOMY_UNAVAILABLE("error.economy-unavailable"),
    NOT_LOADED("error.not-loaded");

    private final String messageKey;

    KitResult(String messageKey) {
        this.messageKey = messageKey;
    }

    public String messageKey() {
        return messageKey;
    }
}
