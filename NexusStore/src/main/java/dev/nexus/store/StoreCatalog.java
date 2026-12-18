package dev.nexus.store;

import dev.nexus.core.item.ItemParser;
import dev.nexus.core.util.ItemSerializer;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;

/** The categories and products read from store.yml. Bad entries are skipped with a warning. */
public final class StoreCatalog {

    private final Map<String, StoreCategory> categories = new LinkedHashMap<>();

    private StoreCatalog() {
    }

    public static StoreCatalog parse(ConfigurationSection root, Logger log) {
        StoreCatalog catalog = new StoreCatalog();
        ConfigurationSection cats = root == null ? null : root.getConfigurationSection("categories");
        if (cats == null) {
            return catalog;
        }
        for (String catId : cats.getKeys(false)) {
            ConfigurationSection c = cats.getConfigurationSection(catId);
            if (c == null) {
                continue;
            }
            String id = catId.toLowerCase(Locale.ROOT);
            List<Product> products = new ArrayList<>();
            ConfigurationSection prods = c.getConfigurationSection("products");
            if (prods != null) {
                for (String productId : prods.getKeys(false)) {
                    ConfigurationSection p = prods.getConfigurationSection(productId);
                    Product product = p == null ? null : product(id, productId, p, log, "categories." + catId + ".products." + productId);
                    if (product != null) {
                        products.add(product);
                    }
                }
            }
            Material icon = ItemParser.parseMaterial(c.getString("icon", "CHEST"));
            String permission = c.getString("permission", "");
            catalog.categories.put(id, new StoreCategory(id, c.getString("name", id), icon == null ? Material.CHEST : icon,
                    c.getInt("slot", -1), permission.isBlank() ? null : permission, c.getStringList("description"), products));
        }
        return catalog;
    }

    private static Product product(String categoryId, String productId, ConfigurationSection s, Logger log, String path) {
        double price = s.getDouble("price", -1);
        if (Double.isNaN(price) || Double.isInfinite(price) || price < 0) {
            log.warning("Skipping " + path + ": it needs a price of 0 or more.");
            return null;
        }
        Material icon = null;
        if (s.contains("icon")) {
            icon = ItemParser.parseMaterial(s.getString("icon", ""));
            if (icon == null || !icon.isItem() || icon.isAir()) {
                log.warning(path + ": unknown icon '" + s.getString("icon") + "', using the default.");
                icon = null;
            }
        }
        ItemStack item = null;
        String encoded = s.getString("item", "");
        if (!encoded.isBlank()) {
            try {
                item = ItemSerializer.fromBase64(encoded);
            } catch (RuntimeException e) {
                log.warning("Skipping " + path + ": the item can't be read (" + e.getMessage() + ").");
                return null;
            }
            if (item == null || item.getType().isAir()) {
                log.warning("Skipping " + path + ": the item is empty.");
                return null;
            }
            item.setAmount(1);
        }
        int amount = item == null ? 0 : Math.max(1, Math.min(item.getMaxStackSize() * 36, s.getInt("amount", 1)));
        String permission = s.getString("permission", "");
        String message = s.getString("message", "");
        return new Product(productId.toLowerCase(Locale.ROOT), categoryId, s.getString("name", productId), icon, price,
                s.getStringList("description"), permission.isBlank() ? null : permission, Math.max(0, s.getInt("limit", 0)),
                item, amount, s.getStringList("commands"), message.isBlank() ? null : message);
    }

    public List<StoreCategory> categories() {
        return List.copyOf(categories.values());
    }

    public Optional<StoreCategory> category(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(categories.get(id.toLowerCase(Locale.ROOT)));
    }

    public Optional<Product> find(String categoryId, String productId) {
        return category(categoryId).flatMap(c -> c.product(productId));
    }

    public int productCount() {
        return categories.values().stream().mapToInt(c -> c.products().size()).sum();
    }
}
