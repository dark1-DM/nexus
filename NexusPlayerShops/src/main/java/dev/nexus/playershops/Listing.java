package dev.nexus.playershops;

import org.bukkit.inventory.ItemStack;

import java.util.UUID;

/** One item type for sale in a player's shop. {@code item} is a single piece; {@code stock} pieces are held by the shop. */
public record Listing(long id, UUID owner, String ownerName, ItemStack item, long priceCents, int stock, long createdAt) {
}
