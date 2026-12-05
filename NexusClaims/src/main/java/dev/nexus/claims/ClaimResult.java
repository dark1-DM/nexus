package dev.nexus.claims;

/** Outcome of a claim operation. Each value maps to a message key in messages.yml (see {@link #messageKey()}). */
public enum ClaimResult {
    CLAIMED("claim.claimed"),
    EXTENDED("claim.extended"),
    UNCLAIMED("claim.unclaimed"),
    DELETED("claim.deleted"),
    RENAMED("claim.renamed"),
    TRUSTED("trust.trusted"),
    UNTRUSTED("trust.untrusted"),
    FLAG_SET("flags.set"),
    WORLD_DISABLED("error.world-disabled"),
    ALREADY_YOURS("error.already-yours"),
    ALREADY_CLAIMED("error.already-claimed"),
    TOO_CLOSE("error.too-close"),
    CHUNK_LIMIT("error.chunk-limit"),
    CLAIM_LIMIT("error.claim-limit"),
    NOT_ENOUGH_MONEY("error.not-enough-money"),
    ECONOMY_UNAVAILABLE("error.economy-unavailable"),
    NOT_CLAIMED("error.not-claimed"),
    NO_PERMISSION("error.not-allowed"),
    INVALID_NAME("error.invalid-name"),
    CANNOT_TRUST_OWNER("trust.cannot-trust-owner"),
    NOT_TRUSTED("trust.not-trusted"),
    FLAG_LOCKED("flags.locked"),
    TRANSFERRED("transfer.done"),
    ALREADY_OWNER("transfer.already-owner"),
    TARGET_LIMIT("transfer.target-limit"),
    TARGET_OFFLINE("transfer.target-offline"),
    PROTECTED_AREA("error.protected-area"),
    SUB_CREATED("subclaim.created"),
    SUB_DELETED("subclaim.deleted"),
    SUB_UPDATED("subclaim.updated"),
    SUB_OUTSIDE("subclaim.outside"),
    SUB_OVERLAP("subclaim.overlap"),
    SUB_LIMIT("subclaim.limit"),
    SUB_EXISTS("subclaim.exists"),
    SUB_TOO_SMALL("subclaim.too-small");

    private final String messageKey;

    ClaimResult(String messageKey) {
        this.messageKey = messageKey;
    }

    public String messageKey() {
        return messageKey;
    }

    public boolean success() {
        return switch (this) {
            case CLAIMED, EXTENDED, UNCLAIMED, DELETED, RENAMED, TRUSTED, UNTRUSTED, FLAG_SET, TRANSFERRED, SUB_CREATED,
                 SUB_DELETED, SUB_UPDATED -> true;
            default -> false;
        };
    }
}
