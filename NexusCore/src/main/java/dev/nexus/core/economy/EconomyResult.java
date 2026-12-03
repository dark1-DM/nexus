package dev.nexus.core.economy;

/**
 * Outcome of an economy transaction.
 *
 * @param success whether the transaction went through
 * @param amount  the amount requested
 * @param balance the balance after the transaction (or current balance on failure)
 * @param error   a short reason on failure, empty on success
 */
public record EconomyResult(boolean success, double amount, double balance, String error) {

    public static EconomyResult ok(double amount, double balance) {
        return new EconomyResult(true, amount, balance, "");
    }

    public static EconomyResult fail(double amount, double balance, String error) {
        return new EconomyResult(false, amount, balance, error == null ? "" : error);
    }
}
