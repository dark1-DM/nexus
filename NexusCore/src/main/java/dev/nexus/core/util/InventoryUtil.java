package dev.nexus.core.util;

import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

import java.util.function.Predicate;

/** Counting, removing and giving items without duplication bugs. Use on the main thread. */
public final class InventoryUtil {

    private InventoryUtil() {
    }

    /** Storage slots only (no armour or off-hand) for player inventories. */
    private static ItemStack[] contents(Inventory inv) {
        return inv instanceof PlayerInventory p ? p.getStorageContents() : inv.getContents();
    }

    private static void setContents(Inventory inv, ItemStack[] items) {
        if (inv instanceof PlayerInventory p) {
            p.setStorageContents(items);
        } else {
            inv.setContents(items);
        }
    }

    /** Number of items similar to {@code template} (ignores amount). */
    public static int count(Inventory inv, ItemStack template) {
        return count(inv, s -> s.isSimilar(template));
    }

    public static int count(Inventory inv, Predicate<ItemStack> filter) {
        int total = 0;
        for (ItemStack s : contents(inv)) {
            if (s != null && !s.getType().isAir() && filter.test(s)) {
                total += s.getAmount();
            }
        }
        return total;
    }

    /**
     * Removes exactly {@code amount} items similar to {@code template}. Removes nothing and returns false when the
     * inventory holds fewer.
     */
    public static boolean remove(Inventory inv, ItemStack template, int amount) {
        return remove(inv, s -> s.isSimilar(template), amount);
    }

    public static boolean remove(Inventory inv, Predicate<ItemStack> filter, int amount) {
        if (amount <= 0) {
            return true;
        }
        if (count(inv, filter) < amount) {
            return false;
        }
        ItemStack[] items = contents(inv);
        int left = amount;
        for (int i = 0; i < items.length && left > 0; i++) {
            ItemStack s = items[i];
            if (s == null || s.getType().isAir() || !filter.test(s)) {
                continue;
            }
            int take = Math.min(left, s.getAmount());
            left -= take;
            if (take == s.getAmount()) {
                items[i] = null;
            } else {
                s.setAmount(s.getAmount() - take);
            }
        }
        setContents(inv, items);
        return true;
    }

    /** How many items like {@code item} fit into the inventory's storage slots. */
    public static int space(Inventory inv, ItemStack item) {
        int max = item.getMaxStackSize();
        int free = 0;
        for (ItemStack s : contents(inv)) {
            if (s == null || s.getType() == Material.AIR) {
                free += max;
            } else if (s.isSimilar(item)) {
                free += Math.max(0, max - s.getAmount());
            }
        }
        return free;
    }

    public static boolean fits(Inventory inv, ItemStack item, int amount) {
        return space(inv, item) >= amount;
    }

    /**
     * Adds {@code amount} copies of {@code item} (any amount, split into stacks). Returns how many did not fit;
     * callers decide whether to drop or store those.
     */
    public static int give(Inventory inv, ItemStack item, int amount) {
        // Only storage slots are filled (never armour or off-hand), matching space().
        ItemStack[] items = contents(inv);
        int max = item.getMaxStackSize();
        int left = amount;
        for (int i = 0; i < items.length && left > 0; i++) {
            ItemStack s = items[i];
            if (s != null && !s.getType().isAir() && s.isSimilar(item) && s.getAmount() < max) {
                int add = Math.min(left, max - s.getAmount());
                s.setAmount(s.getAmount() + add);
                left -= add;
            }
        }
        for (int i = 0; i < items.length && left > 0; i++) {
            if (items[i] == null || items[i].getType().isAir()) {
                int add = Math.min(left, max);
                items[i] = item.asQuantity(add);
                left -= add;
            }
        }
        setContents(inv, items);
        return left;
    }
    /** True when all the stacks fit together into the storage slots (checked on a copy; nothing is changed). */
    public static boolean fitsAll(Inventory inv, java.util.List<ItemStack> stacks) {
        ItemStack[] items = contents(inv);
        ItemStack[] copy = new ItemStack[items.length];
        for (int i = 0; i < items.length; i++) {
            copy[i] = items[i] == null ? null : items[i].clone();
        }
        for (ItemStack stack : stacks) {
            if (stack == null || stack.getType().isAir()) {
                continue;
            }
            int max = stack.getMaxStackSize();
            int left = stack.getAmount();
            for (int i = 0; i < copy.length && left > 0; i++) {
                ItemStack s = copy[i];
                if (s != null && !s.getType().isAir() && s.isSimilar(stack) && s.getAmount() < max) {
                    int add = Math.min(left, max - s.getAmount());
                    s.setAmount(s.getAmount() + add);
                    left -= add;
                }
            }
            for (int i = 0; i < copy.length && left > 0; i++) {
                if (copy[i] == null || copy[i].getType().isAir()) {
                    int add = Math.min(left, max);
                    copy[i] = stack.asQuantity(add);
                    left -= add;
                }
            }
            if (left > 0) {
                return false;
            }
        }
        return true;
    }

    /**
     * True when every entry of {@code slots} (inventory storage slot index to an expected stack) still holds a similar
     * stack with at least that amount. Used by Trade and Mail to check that the items a player put on offer are still
     * in their inventory just before they are taken. API 9.
     */
    public static boolean holdsSlots(Inventory inv, java.util.Map<Integer, ItemStack> slots) {
        ItemStack[] items = contents(inv);
        for (var entry : slots.entrySet()) {
            int index = entry.getKey();
            ItemStack expected = entry.getValue();
            if (index < 0 || index >= items.length || expected == null) {
                return false;
            }
            ItemStack have = items[index];
            if (have == null || have.getType().isAir() || !have.isSimilar(expected) || have.getAmount() < expected.getAmount()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Takes the stacks of {@code slots} out of the inventory (see {@link #holdsSlots}). All or nothing: when anything
     * changed, nothing is taken and false is returned. API 9.
     */
    public static boolean takeSlots(Inventory inv, java.util.Map<Integer, ItemStack> slots) {
        if (!holdsSlots(inv, slots)) {
            return false;
        }
        ItemStack[] items = contents(inv);
        for (var entry : slots.entrySet()) {
            ItemStack have = items[entry.getKey()];
            int left = have.getAmount() - entry.getValue().getAmount();
            items[entry.getKey()] = left <= 0 ? null : have.asQuantity(left);
        }
        setContents(inv, items);
        return true;
    }
}
