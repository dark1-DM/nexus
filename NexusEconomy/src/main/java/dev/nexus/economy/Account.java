package dev.nexus.economy;

import java.util.UUID;

/** A balance held by NexusEconomy. Mutated only by {@link Ledger} under its lock. */
public final class Account {

    private final UUID uuid;
    private String name;
    private long balance;
    private final long createdAt;
    private long updatedAt;
    /** The balance as it was last known to match the database (shared mode): the unsaved change is {@code balance - synced}. */
    private long synced;
    /** True after an absolute set (admin set/reset): the next write replaces the stored balance instead of adding a change. */
    private boolean absolute;

    public Account(UUID uuid, String name, long balance, long createdAt, long updatedAt) {
        this.uuid = uuid;
        this.name = name;
        this.balance = balance;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
        this.synced = balance;
    }

    public UUID uuid() {
        return uuid;
    }

    public String name() {
        return name;
    }

    public long balance() {
        return balance;
    }

    public long createdAt() {
        return createdAt;
    }

    public long updatedAt() {
        return updatedAt;
    }

    void name(String name) {
        this.name = name;
    }

    void balance(long balance, long now) {
        this.balance = balance;
        this.updatedAt = now;
    }

    long synced() {
        return synced;
    }

    void synced(long value) {
        this.synced = value;
    }

    boolean absolute() {
        return absolute;
    }

    void absolute(boolean value) {
        this.absolute = value;
    }

    Account copy() {
        Account c = new Account(uuid, name, balance, createdAt, updatedAt);
        c.synced = synced;
        c.absolute = absolute;
        return c;
    }
}
