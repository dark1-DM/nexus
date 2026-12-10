package dev.nexus.loot.distribution;

import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Items from one roll that any participant may take, first come first served. Taking is atomic: an item goes to exactly one
 * player even when several click in the same tick.
 */
public final class LootPool {

    private final List<ItemStack> items;
    private final List<UUID> takenBy;
    private final java.util.Set<UUID> participants;
    private final long expiresAt;

    public LootPool(List<ItemStack> items, java.util.Set<UUID> participants, long expiresAt) {
        this.items = new ArrayList<>(items.stream().map(ItemStack::clone).toList());
        this.takenBy = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            takenBy.add(null);
        }
        this.participants = java.util.Set.copyOf(participants);
        this.expiresAt = expiresAt;
    }

    public synchronized int size() {
        return items.size();
    }

    public synchronized ItemStack peek(int index) {
        return takenBy.get(index) == null ? items.get(index).clone() : null;
    }

    public boolean mayTake(UUID player) {
        return participants.contains(player);
    }

    public boolean expired(long now) {
        return now >= expiresAt;
    }

    /** Takes item {@code index} for {@code player}; null when it is gone, the player is not a participant or the pool expired. */
    public synchronized ItemStack take(UUID player, int index, long now) {
        if (index < 0 || index >= items.size() || takenBy.get(index) != null || !participants.contains(player) || expired(now)) {
            return null;
        }
        takenBy.set(index, player);
        return items.get(index).clone();
    }

    public synchronized List<ItemStack> remaining() {
        List<ItemStack> out = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            if (takenBy.get(i) == null) {
                out.add(items.get(i).clone());
            }
        }
        return out;
    }

    public synchronized boolean empty() {
        return takenBy.stream().allMatch(java.util.Objects::nonNull);
    }
}
