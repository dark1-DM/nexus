package dev.nexus.economy;

/** Kind of a transaction-history row. Every row is written from the point of view of one account. */
public enum TxType {
    PAY_SENT, PAY_RECEIVED, PAY_TAX, DEPOSIT, WITHDRAW, ADMIN_GIVE, ADMIN_TAKE, ADMIN_SET, START, IMPORT
}
