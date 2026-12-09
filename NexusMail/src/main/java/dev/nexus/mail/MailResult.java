package dev.nexus.mail;

/** Outcome of a mail action; {@link #messageKey()} is the key in messages.yml shown to the player. */
public enum MailResult {
    OK("mail.ok"),
    SELF("error.self"),
    NO_PERMISSION("error.no-permission-attach"),
    EMPTY("error.empty"),
    TOO_LONG("error.too-long"),
    TOO_MANY_ITEMS("error.too-many-items"),
    BLOCKED_ITEM("error.blocked-item"),
    BAD_MONEY("error.bad-money"),
    ITEMS_CHANGED("error.items-changed"),
    NO_ECONOMY("error.no-economy"),
    CANNOT_AFFORD("error.cannot-afford"),
    ON_COOLDOWN("error.cooldown"),
    RECIPIENT_BLOCKS_YOU("error.recipient-blocks"),
    INBOX_FULL("error.inbox-full"),
    ITEMS_TOO_BIG("error.items-too-big"),
    NOT_FOUND("error.mail-not-found"),
    ALREADY_CLAIMED("error.already-claimed"),
    NOTHING_TO_CLAIM("error.nothing-to-claim"),
    NO_SPACE("error.no-space"),
    HAS_UNCLAIMED("error.has-unclaimed"),
    NOT_LOADED("error.not-loaded"),
    NO_RECIPIENT("error.no-recipient"),
    DISABLED("error.disabled"),
    FAILED("error.failed");

    private final String messageKey;

    MailResult(String messageKey) {
        this.messageKey = messageKey;
    }

    public String messageKey() {
        return messageKey;
    }

    public boolean success() {
        return this == OK;
    }
}
