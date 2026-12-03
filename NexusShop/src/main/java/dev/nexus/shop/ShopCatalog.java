package dev.nexus.shop;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.ItemParser;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;

/** Categories and items parsed from shop.yml. Invalid entries are skipped with a warning naming the path. */
public final class ShopCatalog {

    private final Map<String, ShopCategory> categories;

    private ShopCatalog(Map<String, ShopCategory> categories) {
        this.categories = categories;
    }

    public static ShopCatalog parse(ConfigFile file, Logger log) {
        Map<String, ShopCategory> out = new LinkedHashMap<>();
        ConfigurationSection root = file.getSection("categories");
        if (root == null) {
            log.warning("shop.yml has no categories section; the shop is empty.");
            return new ShopCatalog(out);
        }
        for (String catId : root.getKeys(false)) {
            ConfigurationSection c = root.getConfigurationSection(catId);
            if (c == null) {
                continue;
            }
            Material icon = ItemParser.parseMaterial(c.getString("icon", "CHEST"));
            List<ShopItem> items = new ArrayList<>();
            ConfigurationSection itemsSection = c.getConfigurationSection("items");
            if (itemsSection != null) {
                for (String itemId : itemsSection.getKeys(false)) {
                    ConfigurationSection s = itemsSection.getConfigurationSection(itemId);
                    ShopItem item = s == null ? null : parseItem(catId, itemId, s, log);
                    if (item != null) {
                        items.add(item);
                    }
                }
            }
            String perm = c.getString("permission", "");
            out.put(catId.toLowerCase(java.util.Locale.ROOT), new ShopCategory(catId.toLowerCase(java.util.Locale.ROOT),
                    c.getString("name", catId), c.getStringList("description"),
                    icon == null ? Material.CHEST : icon, c.getInt("slot", -1),
                    perm.isBlank() ? null : perm, List.copyOf(items)));
        }
        return new ShopCatalog(out);
    }

    private static ShopItem parseItem(String catId, String itemId, ConfigurationSection s, Logger log) {
        String path = "categories." + catId + ".items." + itemId;
        ItemStack stack;
        if (s.isString("serialized")) {
            try {
                stack = dev.nexus.core.util.ItemSerializer.fromBase64(s.getString("serialized"));
            } catch (RuntimeException e) {
                log.warning("Skipping " + path + ": the serialized item can't be read (" + e.getMessage() + ")");
                return null;
            }
        } else if (s.isConfigurationSection("item")) {
            stack = ItemParser.parse(s.getConfigurationSection("item"), null);
        } else {
            Material m = ItemParser.parseMaterial(s.getString("material", ""));
            if (m == null || !m.isItem() || m.isAir()) {
                log.warning("Skipping " + path + ": unknown material '" + s.getString("material") + "'");
                return null;
            }
            stack = ItemStack.of(m);
        }
        if (stack == null || stack.getType().isAir()) {
            log.warning("Skipping " + path + ": invalid item");
            return null;
        }
        stack.setAmount(1);
        int unit = Math.max(1, Math.min(stack.getMaxStackSize() * 36, s.getInt("amount", 1)));
        double buy = s.getDouble("buy", -1);
        double sell = s.getDouble("sell", -1);
        for (String key : new String[]{"buy", "sell"}) {
            double v = key.equals("buy") ? buy : sell;
            if (s.contains(key) && (v < 0 && v != -1 || Double.isNaN(v) || Double.isInfinite(v))) {
                log.warning(path + ": " + key + " price " + s.get(key) + " is not a valid price; " + key
                        + "ing is off for this item (use -1 or leave it out on purpose).");
            }
        }
        if (Double.isNaN(buy) || Double.isInfinite(buy)) {
            buy = -1;
        }
        if (Double.isNaN(sell) || Double.isInfinite(sell)) {
            sell = -1;
        }
        if (buy < 0 && sell < 0) {
            log.warning("Skipping " + path + ": it has neither a buy nor a sell price");
            return null;
        }
        if (buy >= 0 && sell > buy) {
            log.warning(path + ": sell price is higher than buy price, players can make infinite money");
        }
        String perm = s.getString("permission", "");
        return new ShopItem(itemId.toLowerCase(java.util.Locale.ROOT), catId.toLowerCase(java.util.Locale.ROOT),
                stack, unit, buy, sell, perm.isBlank() ? null : perm, StockRule.parse(s.getConfigurationSection("stock")));
    }

    public List<ShopCategory> categories() {
        return List.copyOf(categories.values());
    }

    public Optional<ShopCategory> category(String id) {
        return id == null ? Optional.empty() : Optional.ofNullable(categories.get(id.toLowerCase(java.util.Locale.ROOT)));
    }

    public List<ShopItem> allItems() {
        List<ShopItem> all = new ArrayList<>();
        categories.values().forEach(c -> all.addAll(c.items()));
        return Collections.unmodifiableList(all);
    }

    /** The first sellable shop item matching the stack. */
    public Optional<ShopItem> sellableFor(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return Optional.empty();
        }
        for (ShopItem item : allItems()) {
            if (item.canSell() && item.matches(stack)) {
                return Optional.of(item);
            }
        }
        return Optional.empty();
    }

    public Optional<ShopItem> find(String categoryId, String itemId) {
        return category(categoryId).flatMap(c -> c.items().stream().filter(i -> i.id().equalsIgnoreCase(itemId)).findFirst());
    }
}
