package dev.nexus.economy;

import java.util.UUID;

/**
 * One row of an account's history.
 *
 * @param account      the account this row belongs to
 * @param amount       signed change in units (negative = money left the account)
 * @param balanceAfter balance after the change, in units
 * @param other        the other player of a payment, or null
 * @param actor        who caused it (admin name, player name or "console"), may be null
 * @param source       plugin that deposited/withdrew via Vault, or import source, may be null
 */
public record Transaction(long id, long time, UUID account, String accountName, TxType type, long amount,
                          long balanceAfter, UUID other, String otherName, String actor, String source, String note) {
}
