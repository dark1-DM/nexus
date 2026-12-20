package dev.nexus.store;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.List;

/**
 * One thing for sale.
 *
 * @param icon       material shown in the menu, or null to use the delivered item (or paper)
 * @param price      price in the store currency
 * @param permission needed to see and buy it, null for everyone
 * @param limit      purchases per player, 0 = unlimited
 * @param item       item given on purchase, or null (amount is {@code amount})
 * @param commands   console commands run after payment; {player} and {uuid} are replaced
 * @param message    sent to the buyer after payment, or null
 */
public record Product(String id, String categoryId, String name, Material icon, double price, List<String> description,
                      String permission, int limit, ItemStack item, int amount, List<String> commands, String message) {

    public Product {
        description = List.copyOf(description);
        commands = List.copyOf(commands);
    }

    /** Key used in the database and in limits: {@code category:product}. */
    public String key() {
        return categoryId + ":" + id;
    }

    public Material displayMaterial() {
        if (icon != null) {
            return icon;
        }
        return item != null ? item.getType() : Material.PAPER;
    }
}
