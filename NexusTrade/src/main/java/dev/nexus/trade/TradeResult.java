package dev.nexus.trade;

/** Outcome of a trade action; {@link #messageKey()} is the message shown to the player. */
public enum TradeResult {
    OK("trade.ok"),
    DISABLED("error.disabled"),
    NO_PERMISSION("error.no-permission"),
    SELF("error.self"),
    OFFLINE("error.offline"),
    TARGET_OFF("error.target-off"),
    ALREADY_TRADING("error.already-trading"),
    TARGET_TRADING("error.target-trading"),
    WORLD_DISABLED("error.world-disabled"),
    TOO_FAR("error.too-far"),
    ON_COOLDOWN("error.cooldown"),
    ALREADY_REQUESTED("error.already-requested"),
    NO_REQUEST("error.no-request"),
    CANCELLED_BY_PLUGIN("error.cancelled-by-plugin"),
    NOT_TRADING("error.not-trading"),
    TOO_MANY_ITEMS("error.too-many-items"),
    BLOCKED_ITEM("error.blocked-item"),
    BAD_MONEY("error.bad-money"),
    NO_ECONOMY("error.no-economy"),
    NO_ITEM("error.no-item"),
    CANNOT_AFFORD("error.cannot-afford"),
    NOTHING_OFFERED("error.nothing-offered"),
    COUNTDOWN("error.countdown"),
    FAILED("error.failed");

    private final String messageKey;

    TradeResult(String messageKey) {
        this.messageKey = messageKey;
    }

    public String messageKey() {
        return messageKey;
    }

    public boolean success() {
        return this == OK;
    }
}
