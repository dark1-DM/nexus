package dev.nexus.rewards;

/** Outcome of claiming a reward; each maps to a message key. */
public enum RewardResult {
    CLAIMED("claimed"),
    ALREADY_CLAIMED("error.already-claimed"),
    NOT_READY("error.not-ready"),
    NO_PERMISSION("error.no-permission"),
    NO_SPACE("error.no-space"),
    UNKNOWN("error.unknown-reward"),
    NOT_LOADED("error.not-loaded"),
    DISABLED("error.disabled"),
    IP_LIMIT("error.ip-limit"),
    TOO_NEW("error.too-new");

    private final String messageKey;

    RewardResult(String messageKey) {
        this.messageKey = messageKey;
    }

    public String messageKey() {
        return messageKey;
    }
}
