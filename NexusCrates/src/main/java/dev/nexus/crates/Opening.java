package dev.nexus.crates;

import java.util.UUID;

/**
 * One crate opening in progress: the prize is chosen and the key taken. {@link CrateService#finish} gives the prize
 * exactly once, however many times it is called (animation end, menu closed, player quit, server stop).
 */
public final class Opening {

    private final String id = UUID.randomUUID().toString();
    private final Crate crate;
    private final CrateReward reward;
    private boolean given;
    /** Completes when the PENDING row is in the database. */
    java.util.concurrent.CompletableFuture<Void> written = java.util.concurrent.CompletableFuture.completedFuture(null);

    Opening(Crate crate, CrateReward reward) {
        this.crate = crate;
        this.reward = reward;
    }

    public String id() {
        return id;
    }

    public Crate crate() {
        return crate;
    }

    public CrateReward reward() {
        return reward;
    }

    public boolean given() {
        return given;
    }

    /** Marks the prize as given; false when it already was. */
    boolean markGiven() {
        if (given) {
            return false;
        }
        given = true;
        return true;
    }
}
