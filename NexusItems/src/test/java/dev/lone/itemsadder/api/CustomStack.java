package dev.lone.itemsadder.api;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.Set;

/**
 * Test stand-in with the same public signatures as ItemsAdder's API class (checked with javap against
 * api-itemsadder 3.6.1): getInstance, byItemStack, getItemStack, getNamespacedID, getNamespacedIdsInRegistry.
 */
public class CustomStack {

    private static final NamespacedKey KEY = new NamespacedKey("itemsadder", "id");
    private final String id;

    private CustomStack(String id) {
        this.id = id;
    }

    public static CustomStack getInstance(String namespacedId) {
        return namespacedId.equals("myitems:gem") ? new CustomStack(namespacedId) : null;
    }

    public static CustomStack byItemStack(ItemStack item) {
        if (item == null || !item.hasItemMeta()) {
            return null;
        }
        String id = item.getItemMeta().getPersistentDataContainer().get(KEY, PersistentDataType.STRING);
        return id == null ? null : new CustomStack(id);
    }

    public static Set<String> getNamespacedIdsInRegistry() {
        return Set.of("myitems:gem");
    }

    public ItemStack getItemStack() {
        ItemStack s = new ItemStack(Material.EMERALD);
        ItemMeta m = s.getItemMeta();
        m.getPersistentDataContainer().set(KEY, PersistentDataType.STRING, id);
        s.setItemMeta(m);
        return s;
    }

    public String getNamespacedID() {
        return id;
    }
}
