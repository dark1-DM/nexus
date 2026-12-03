package dev.nexus.economy;

import java.util.UUID;

/** A balance held by NexusEconomy. Mutated only by {@link Ledger} under its lock. */
public final class Account {

    private final UUID uuid;
    private String name;
    private long balance;
    private final long createdAt;
    private long updatedAt;

    public Account(UUID uuid, String name, long balance, long createdAt, long updatedAt) {
        this.uuid = uuid;
        this.name = name;
        this.balance = balance;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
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

    Account copy() {
        return new Account(uuid, name, balance, createdAt, updatedAt);
    }
}
