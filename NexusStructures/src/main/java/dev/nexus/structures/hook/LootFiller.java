package dev.nexus.structures.hook;

import org.bukkit.inventory.ItemStack;

import java.util.List;

/** Rolls the items for a chest. Implemented by the NexusLoot hook; absent when NexusLoot is not installed. */
public interface LootFiller {

    boolean has(String table);

    List<ItemStack> roll(String table, String world);
}
