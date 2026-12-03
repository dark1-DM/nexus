package dev.nexus.shop;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.util.ItemSerializer;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Changes shop.yml from in-game (the editor menus and /shop admin commands). Every change is saved straight away and
 * the catalogue is rebuilt; comments and other entries in shop.yml are kept.
 */
public final class ShopEditor {

    public static final String PERMISSION = "nexusshop.admin.edit";
    public static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");

    private final NexusShop plugin;

    public ShopEditor(NexusShop plugin) {
        this.plugin = plugin;
    }

    private ConfigFile file() {
        return plugin.shopFile();
    }

    private void commit() {
        file().save();
        plugin.rebuildCatalog();
    }

    private static String itemPath(String category, String item) {
        return "categories." + category.toLowerCase(Locale.ROOT) + ".items." + item.toLowerCase(Locale.ROOT);
    }

    public boolean addCategory(String id, Material icon, String name) {
        String key = id.toLowerCase(Locale.ROOT);
        if (!ID.matcher(key).matches() || plugin.shop().catalog().category(key).isPresent()) {
            return false;
        }
        file().set("categories." + key + ".name", name == null ? "<#4F8CFF>" + Character.toUpperCase(key.charAt(0)) + key.substring(1) : name);
        file().set("categories." + key + ".icon", (icon == null ? Material.CHEST : icon).name());
        file().set("categories." + key + ".description", java.util.List.of());
        commit();
        return true;
    }

    public boolean removeCategory(String id) {
        if (plugin.shop().catalog().category(id).isEmpty()) {
            return false;
        }
        file().set("categories." + id.toLowerCase(Locale.ROOT), null);
        commit();
        return true;
    }

    public boolean setCategoryIcon(String id, Material icon) {
        if (plugin.shop().catalog().category(id).isEmpty() || icon == null || !icon.isItem()) {
            return false;
        }
        file().set("categories." + id.toLowerCase(Locale.ROOT) + ".icon", icon.name());
        commit();
        return true;
    }

    /**
     * Adds (or replaces) an item. Plain items are stored as {@code material}; items with a name, lore, enchantments
     * or other data are stored exactly ({@code serialized}). A negative price means "can't be bought/sold".
     */
    public boolean addItem(String category, String id, ItemStack stack, int unit, double buy, double sell) {
        String key = id.toLowerCase(Locale.ROOT);
        if (plugin.shop().catalog().category(category).isEmpty() || !ID.matcher(key).matches()
                || stack == null || stack.getType().isAir() || (buy < 0 && sell < 0)) {
            return false;
        }
        String base = itemPath(category, key);
        file().set(base, null);
        ItemStack one = stack.asOne();
        if (one.isSimilar(new ItemStack(one.getType()))) {
            file().set(base + ".material", one.getType().name());
        } else {
            file().set(base + ".serialized", ItemSerializer.toBase64(one));
        }
        file().set(base + ".amount", Math.max(1, unit));
        file().set(base + ".buy", buy < 0 ? -1 : buy);
        file().set(base + ".sell", sell < 0 ? -1 : sell);
        commit();
        return true;
    }

    public boolean removeItem(String category, String id) {
        if (plugin.shop().catalog().find(category, id).isEmpty()) {
            return false;
        }
        file().set(itemPath(category, id), null);
        commit();
        return true;
    }

    /** Sets both prices (negative = off). Refuses to turn both off; delete the item instead. */
    public boolean setPrices(String category, String id, double buy, double sell) {
        if (plugin.shop().catalog().find(category, id).isEmpty() || (buy < 0 && sell < 0)) {
            return false;
        }
        file().set(itemPath(category, id) + ".buy", buy < 0 ? -1 : buy);
        file().set(itemPath(category, id) + ".sell", sell < 0 ? -1 : sell);
        commit();
        return true;
    }

    public boolean setUnit(String category, String id, int unit) {
        var item = plugin.shop().catalog().find(category, id);
        if (item.isEmpty() || unit < 1 || unit > item.get().item().getMaxStackSize() * 36) {
            return false;
        }
        file().set(itemPath(category, id) + ".amount", unit);
        commit();
        return true;
    }

    /**
     * Changes one stock setting of an item: {@code amount}, {@code per-player}, {@code per-player-sell} (a number, or
     * negative to remove the limit) or {@code restock} (a duration such as 1d, or "never"). Removes the whole stock
     * section when no limit is left.
     */
    public boolean setStock(String category, String id, String key, Object value) {
        if (plugin.shop().catalog().find(category, id).isEmpty()) {
            return false;
        }
        String base = itemPath(category, id) + ".stock";
        file().set(base + "." + key, value instanceof Integer n && n < 0 ? null : value);
        var section = file().getSection(base);
        if (section != null && section.getInt("amount", -1) < 0 && section.getInt("per-player", -1) < 0
                && section.getInt("per-player-sell", -1) < 0) {
            file().set(base, null);
        }
        commit();
        return true;
    }

    /** Parses a price typed by an admin: a number, or "off" / "-" / "none" for "not possible". NaN when invalid. */
    public static double parsePrice(String text) {
        String t = text.trim().toLowerCase(Locale.ROOT).replace(",", "").replace("$", "");
        if (t.equals("off") || t.equals("-") || t.equals("none") || t.equals("-1")) {
            return -1;
        }
        try {
            double d = Double.parseDouble(t);
            return d >= 0 && Double.isFinite(d) ? d : Double.NaN;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
