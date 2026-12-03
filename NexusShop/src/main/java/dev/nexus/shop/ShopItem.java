package dev.nexus.shop;

import dev.nexus.menus.IconPickerMenu;
import dev.nexus.core.message.TextFormatter;
import org.bukkit.inventory.ItemStack;

/**
 * One item for sale.
 *
 * @param item       the item given/taken, amount 1 (matching uses {@link ItemStack#isSimilar})
 * @param unit       items per transaction unit (prices are per unit)
 * @param buyPrice   price to buy one unit, or a negative number when it can't be bought
 * @param sellPrice  money for selling one unit, or a negative number when it can't be sold
 * @param permission extra permission needed to buy or sell (null = none)
 * @param stock      stock and per-player limits (null = unlimited)
 */
public record ShopItem(String id, String categoryId, ItemStack item, int unit, double buyPrice, double sellPrice,
                       String permission, StockRule stock) {

    public boolean canBuy() {
        return buyPrice >= 0;
    }

    public boolean canSell() {
        return sellPrice >= 0;
    }

    /** Display name: the item's custom name, or the material in words. */
    public String displayName() {
        var meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            return TextFormatter.plain(meta.displayName());
        }
        return IconPickerMenu.pretty(item.getType());
    }

    public boolean matches(ItemStack stack) {
        return stack != null && stack.isSimilar(item);
    }
}
