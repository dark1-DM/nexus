package dev.nexus.core.social;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * The one block list of the network ("owner does not want to hear from other"). NexusFriends provides it through Bukkit's
 * ServicesManager; Chat, Mail and Trade ask it before they deliver anything. Without NexusFriends nobody is blocked.
 */
public interface BlockList {

    /** Fast answer from memory. Accurate for players who are online (their list is loaded at login); false for anyone else. */
    boolean blocked(UUID owner, UUID other);

    /** Reads the database when the owner is offline. */
    CompletableFuture<Boolean> blockedAsync(UUID owner, UUID other);

    CompletableFuture<Void> block(UUID owner, UUID other, String otherName);

    CompletableFuture<Void> unblock(UUID owner, UUID other);
}
