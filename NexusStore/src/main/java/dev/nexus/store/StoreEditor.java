package dev.nexus.store;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.util.ItemSerializer;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Changes store.yml from in game (the editor menus and the admin subcommands). Every change is saved straight away
 * and the catalogue is rebuilt; comments and entries the editor doesn't know are kept.
 */
public final class StoreEditor {

    public static final String PERMISSION = "nexusstore.admin.edit";
    public static final Pattern ID = Pattern.compile("[a-z0-9_-]{1,32}");

    private final NexusStore plugin;

    public StoreEditor(NexusStore plugin) {
        this.plugin = plugin;
    }

    private ConfigFile file() {
        return plugin.storeFile();
    }

    private void commit() {
        file().save();
        plugin.rebuildCatalog();
    }

    private static String catPath(String category) {
        return "categories." + category.toLowerCase(Locale.ROOT);
    }

    private static String path(String category, String product) {
        return catPath(category) + ".products." + product.toLowerCase(Locale.ROOT);
    }

    private boolean has(String category, String product) {
        return plugin.store().catalog().find(category, product).isPresent();
    }

    public boolean addCategory(String id, Material icon) {
        String key = id.toLowerCase(Locale.ROOT);
        if (!ID.matcher(key).matches() || plugin.store().catalog().category(key).isPresent()) {
            return false;
        }
        file().set(catPath(key) + ".name", "<#4F8CFF>" + Character.toUpperCase(key.charAt(0)) + key.substring(1));
        file().set(catPath(key) + ".icon", (icon == null ? Material.CHEST : icon).name());
        file().set(catPath(key) + ".description", List.of());
        commit();
        return true;
    }

    public boolean removeCategory(String id) {
        if (plugin.store().catalog().category(id).isEmpty()) {
            return false;
        }
        file().set(catPath(id), null);
        commit();
        return true;
    }

    public boolean setCategoryIcon(String id, Material icon) {
        if (plugin.store().catalog().category(id).isEmpty() || icon == null || !icon.isItem() || icon.isAir()) {
            return false;
        }
        file().set(catPath(id) + ".icon", icon.name());
        commit();
        return true;
    }

    /**
     * Adds a product. A held item becomes the icon and, when {@code give} is true, the item given on purchase.
     * Without an item the product only runs commands (add them in the editor).
     */
    public boolean addProduct(String category, String id, ItemStack held, boolean give, double price) {
        String key = id.toLowerCase(Locale.ROOT);
        if (plugin.store().catalog().category(category).isEmpty() || !ID.matcher(key).matches() || has(category, key)
                || Double.isNaN(price) || Double.isInfinite(price) || price < 0) {
            return false;
        }
        String base = path(category, key);
        file().set(base + ".name", "<#4F8CFF>" + key);
        file().set(base + ".price", price);
        file().set(base + ".limit", 0);
        file().set(base + ".description", List.of());
        file().set(base + ".commands", List.of());
        if (held != null && !held.getType().isAir()) {
            file().set(base + ".icon", held.getType().name());
            if (give) {
                setItemRaw(base, held);
            }
        } else {
            file().set(base + ".icon", Material.PAPER.name());
        }
        commit();
        return true;
    }

    private void setItemRaw(String base, ItemStack held) {
        ItemStack one = held.asOne();
        file().set(base + ".item", ItemSerializer.toBase64(one));
        file().set(base + ".amount", Math.max(1, held.getAmount()));
    }

    public boolean removeProduct(String category, String id) {
        if (!has(category, id)) {
            return false;
        }
        file().set(path(category, id), null);
        commit();
        return true;
    }

    public boolean setPrice(String category, String id, double price) {
        if (!has(category, id) || Double.isNaN(price) || Double.isInfinite(price) || price < 0) {
            return false;
        }
        file().set(path(category, id) + ".price", price);
        commit();
        return true;
    }

    public boolean setName(String category, String id, String name) {
        if (!has(category, id) || name == null || name.isBlank()) {
            return false;
        }
        file().set(path(category, id) + ".name", name.strip());
        commit();
        return true;
    }

    public boolean setLimit(String category, String id, int limit) {
        if (!has(category, id) || limit < 0) {
            return false;
        }
        file().set(path(category, id) + ".limit", limit);
        commit();
        return true;
    }

    /** Null or blank removes the requirement. */
    public boolean setPermission(String category, String id, String permission) {
        if (!has(category, id)) {
            return false;
        }
        file().set(path(category, id) + ".permission", permission == null || permission.isBlank() ? null : permission.strip());
        commit();
        return true;
    }

    public boolean setMessage(String category, String id, String message) {
        if (!has(category, id)) {
            return false;
        }
        file().set(path(category, id) + ".message", message == null || message.isBlank() ? null : message.strip());
        commit();
        return true;
    }

    public boolean setIcon(String category, String id, Material icon) {
        if (!has(category, id) || icon == null || !icon.isItem() || icon.isAir()) {
            return false;
        }
        file().set(path(category, id) + ".icon", icon.name());
        commit();
        return true;
    }

    /** Null removes the given item. */
    public boolean setItem(String category, String id, ItemStack held) {
        if (!has(category, id)) {
            return false;
        }
        String base = path(category, id);
        if (held == null || held.getType().isAir()) {
            file().set(base + ".item", null);
            file().set(base + ".amount", null);
        } else {
            setItemRaw(base, held);
        }
        commit();
        return true;
    }

    /** Adds a line to a list setting ({@code description} or {@code commands}); null clears the list. */
    public boolean addLine(String category, String id, String key, String line) {
        if (!has(category, id) || !(key.equals("description") || key.equals("commands"))) {
            return false;
        }
        List<String> lines = new ArrayList<>(file().getStringList(path(category, id) + "." + key));
        if (line == null) {
            lines.clear();
        } else if (line.isBlank()) {
            return false;
        } else {
            lines.add(line.strip());
        }
        file().set(path(category, id) + "." + key, lines);
        commit();
        return true;
    }

    /** Parses a price typed by an admin. NaN when it isn't a number of 0 or more. */
    public static double parsePrice(String text) {
        String t = text.trim().toLowerCase(Locale.ROOT).replace(",", "");
        try {
            double d = Double.parseDouble(t);
            return d >= 0 && Double.isFinite(d) ? d : Double.NaN;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
