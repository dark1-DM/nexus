package dev.nexus.core.util;

import org.bukkit.inventory.ItemStack;

import java.util.Base64;

/**
 * Stores item stacks as text (Base64 of Paper's versioned item format), so stored items survive Minecraft updates
 * and can live in any SQL text column.
 */
public final class ItemSerializer {

    private ItemSerializer() {
    }

    public static String toBase64(ItemStack item) {
        return Base64.getEncoder().encodeToString(item.serializeAsBytes());
    }

    /** Returns the item, or null when the text is not a valid stored item. */
    public static ItemStack fromBase64(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            return ItemStack.deserializeBytes(Base64.getDecoder().decode(text));
        } catch (RuntimeException e) {
            return null;
        }
    }
}
