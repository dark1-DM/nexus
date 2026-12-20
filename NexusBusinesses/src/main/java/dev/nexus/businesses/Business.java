package dev.nexus.businesses;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** A business: an owner, employees with salaries, and a bank account (the Bank account with the business id). */
public final class Business {

    public static final class Employee {
        private final UUID id;
        private volatile String name;
        private volatile long salaryCents;
        private final long joinedAt;

        public Employee(UUID id, String name, long salaryCents, long joinedAt) {
            this.id = id;
            this.name = name;
            this.salaryCents = salaryCents;
            this.joinedAt = joinedAt;
        }

        public UUID id() {
            return id;
        }

        public String name() {
            return name;
        }

        public void name(String name) {
            this.name = name;
        }

        public long salaryCents() {
            return salaryCents;
        }

        void salaryCents(long cents) {
            this.salaryCents = cents;
        }

        public long joinedAt() {
            return joinedAt;
        }
    }

    private final UUID id;
    private volatile String name;
    private volatile UUID owner;
    private volatile String ownerName;
    private final long createdAt;
    private volatile boolean hiring;
    private volatile long turnoverCents;
    private final Map<UUID, Employee> employees = new ConcurrentHashMap<>();

    public Business(UUID id, String name, UUID owner, String ownerName, long createdAt, boolean hiring, long turnoverCents) {
        this.id = id;
        this.name = name;
        this.owner = owner;
        this.ownerName = ownerName;
        this.createdAt = createdAt;
        this.hiring = hiring;
        this.turnoverCents = turnoverCents;
    }

    /** Also the id of the business's Bank account. */
    public UUID id() {
        return id;
    }

    public String name() {
        return name;
    }

    void name(String name) {
        this.name = name;
    }

    public UUID owner() {
        return owner;
    }

    public String ownerName() {
        return ownerName;
    }

    void owner(UUID owner, String ownerName) {
        this.owner = owner;
        this.ownerName = ownerName;
    }

    public long createdAt() {
        return createdAt;
    }

    public boolean hiring() {
        return hiring;
    }

    void hiring(boolean hiring) {
        this.hiring = hiring;
    }

    public long turnoverCents() {
        return turnoverCents;
    }

    void turnoverCents(long cents) {
        this.turnoverCents = cents;
    }

    public Map<UUID, Employee> employees() {
        return employees;
    }

    public boolean isMember(UUID player) {
        return owner.equals(player) || employees.containsKey(player);
    }
}
