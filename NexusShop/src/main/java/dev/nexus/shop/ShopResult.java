package dev.nexus.shop;

/** Outcome of a shop transaction; each maps to a message key. */
public enum ShopResult {
    BOUGHT("shop.bought"),
    SOLD("shop.sold"),
    NOTHING_TO_SELL("error.nothing-to-sell"),
    NOT_ENOUGH_MONEY("error.not-enough-money"),
    NOT_ENOUGH_ITEMS("error.not-enough-items"),
    INVENTORY_FULL("error.inventory-full"),
    CANNOT_BUY("error.cannot-buy"),
    CANNOT_SELL("error.cannot-sell"),
    NO_PERMISSION("error.no-permission"),
    ECONOMY_UNAVAILABLE("error.economy-unavailable"),
    INVALID_AMOUNT("error.invalid-amount"),
    OUT_OF_STOCK("error.out-of-stock"),
    STOCK_TOO_LOW("error.stock-too-low"),
    BUY_LIMIT("error.buy-limit"),
    SELL_LIMIT("error.sell-limit"),
    LIMITS_LOADING("error.limits-loading");

    private final String messageKey;

    ShopResult(String messageKey) {
        this.messageKey = messageKey;
    }

    public String messageKey() {
        return messageKey;
    }

    public boolean success() {
        return this == BOUGHT || this == SOLD;
    }
}
