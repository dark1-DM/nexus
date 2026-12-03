package dev.nexus.economy;

/** Outcome of a balance change. {@code balance} is the balance after (or unchanged balance on failure), in units. */
public record LedgerResult(boolean success, Reason reason, long amount, long balance) {

    public enum Reason { OK, INVALID_AMOUNT, INSUFFICIENT_FUNDS, MAX_BALANCE, NO_ACCOUNT, NO_ECONOMY, PROVIDER_ERROR }

    static LedgerResult ok(long amount, long balance) {
        return new LedgerResult(true, Reason.OK, amount, balance);
    }

    static LedgerResult fail(Reason reason, long amount, long balance) {
        return new LedgerResult(false, reason, amount, balance);
    }
}
