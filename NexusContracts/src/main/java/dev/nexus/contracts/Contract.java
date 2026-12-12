package dev.nexus.contracts;

import org.bukkit.inventory.ItemStack;

import java.util.UUID;

/** One contract. COMMISSION and DELIVERY ask for items (DELIVERY hands them to a named recipient); BOUNTY pays whoever kills the target. */
public record Contract(long id, String ref, Type type, UUID creator, String creatorName, UUID target, String targetName, ItemStack item, int amount, long rewardCents,
                       State state, UUID taker, long createdAt, long expiresAt) {

    public enum Type { COMMISSION, DELIVERY, BOUNTY }

    public enum State { PENDING, OPEN, DONE, CANCELLED, EXPIRED }
}
