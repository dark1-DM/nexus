package dev.nexus.auction;

/** Outcome of an auction action; each maps to a message key. */
public enum AuctionResult {
    LISTED("auction.listed", true),
    BOUGHT("auction.bought", true),
    CANCELLED("auction.cancelled", true),
    CANCELLED_TO_BOX("auction.cancelled-to-box", true),
    REMOVED("auction.removed", true),
    CLAIMED("auction.claimed", true),
    BID_PLACED("auction.bid-placed", true),
    BID_TOO_LOW("error.bid-too-low", false),
    BIDDING_ONLY("error.bidding-only", false),
    HAS_BIDS("error.has-bids", false),
    ALREADY_HIGHEST("error.already-highest", false),
    BIDDING_DISABLED("error.bidding-disabled", false),
    NO_ITEM("error.no-item", false),
    INVALID_PRICE("error.invalid-price", false),
    INVALID_AMOUNT("error.invalid-amount", false),
    BLACKLISTED("error.blacklisted", false),
    DAMAGED("error.damaged", false),
    LIMIT_REACHED("error.limit-reached", false),
    CANT_AFFORD_FEE("error.cant-afford-fee", false),
    NOT_FOUND("error.not-found", false),
    OWN_LISTING("error.own-listing", false),
    NOT_ENOUGH_MONEY("error.not-enough-money", false),
    INVENTORY_FULL("error.inventory-full", false),
    NOT_ALLOWED("error.not-allowed", false),
    ECONOMY_UNAVAILABLE("error.economy-unavailable", false),
    PAYMENT_FAILED("error.payment-failed", false),
    BUSY("error.busy", false),
    DATABASE_ERROR("error.database", false);

    private final String messageKey;
    private final boolean success;

    AuctionResult(String messageKey, boolean success) {
        this.messageKey = messageKey;
        this.success = success;
    }

    public String messageKey() {
        return messageKey;
    }

    public boolean success() {
        return success;
    }
}
