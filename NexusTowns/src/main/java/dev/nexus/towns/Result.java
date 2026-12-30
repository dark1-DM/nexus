package dev.nexus.towns;

/** Outcome of a town action; {@link #key()} is the message key. */
public enum Result {
    OK("done.ok"),
    CREATED("done.created"),
    INVALID_NAME("error.invalid-name"),
    NAME_TAKEN("error.name-taken"),
    IN_TOWN("error.in-town"),
    NOT_IN_TOWN("error.not-in-town"),
    NO_PERMISSION("error.no-permission"),
    CHUNK_TAKEN("error.chunk-taken"),
    WORLD_DISABLED("error.world-disabled"),
    PROTECTED_AREA("error.protected-area"),
    NOT_ADJACENT("error.not-adjacent"),
    CHUNK_LIMIT("error.chunk-limit"),
    NO_FUNDS("error.no-funds"),
    NO_TREASURY_FUNDS("error.no-treasury-funds"),
    NOT_SAFE("error.not-safe"),
    BUSY("error.busy"),
    LOADING("error.loading"),
    FULL("error.full"),
    NOT_INVITED("error.not-invited"),
    MAYOR_CANNOT_LEAVE("error.mayor-cannot-leave"),
    NOT_A_RESIDENT("error.not-a-resident"),
    SELF("error.self"),
    NOT_TOWN_CHUNK("error.not-town-chunk"),
    LAST_CHUNK("error.last-chunk"),
    PLOT_NOT_FOR_SALE("error.plot-not-for-sale"),
    PLOT_OWNED("error.plot-owned"),
    NOT_PLOT_OWNER("error.not-plot-owner"),
    TAX_TOO_HIGH("error.tax-too-high"),
    BAD_AMOUNT("error.bad-amount"),
    CLOSED("error.closed"),
    FAILED("error.failed");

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
