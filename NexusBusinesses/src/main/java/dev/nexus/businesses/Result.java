package dev.nexus.businesses;

/** Outcome of a business action; {@link #key()} is the message key. */
public enum Result {
    OK("done.ok"),
    CREATED("done.created"),
    INVALID_NAME("error.invalid-name"),
    NAME_TAKEN("error.name-taken"),
    IN_BUSINESS("error.in-business"),
    NOT_IN_BUSINESS("error.not-in-business"),
    NO_PERMISSION("error.no-permission"),
    NO_FUNDS("error.no-funds"),
    NO_BUSINESS_FUNDS("error.no-business-funds"),
    NOT_SAFE("error.not-safe"),
    LOADING("error.loading"),
    BUSY("error.busy"),
    FULL("error.full"),
    NOT_INVITED("error.not-invited"),
    NOT_HIRING("error.not-hiring"),
    OWNER_CANNOT_LEAVE("error.owner-cannot-leave"),
    NOT_AN_EMPLOYEE("error.not-an-employee"),
    SELF("error.self"),
    SALARY_TOO_HIGH("error.salary-too-high"),
    BAD_AMOUNT("error.bad-amount"),
    BANK_CAP("error.bank-cap"),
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
