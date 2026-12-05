package dev.nexus.core.reward;

import dev.nexus.core.item.ItemParser;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.ItemSerializer;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Reward items from YAML. Each entry is either an item made in-game ({@code serialized: <base64>}, written by the
 * admin "save from inventory" commands), a custom item ({@code item: "nexus:ruby_sword"}, {@code amount}; see
 * {@link dev.nexus.core.item.CustomItemService}), or the {@link ItemParser} keys plus:
 * <pre>
 * enchantments: { sharpness: 5, unbreaking: 3 }   # Minecraft enchantment keys, any level
 * unbreakable: true
 * hide-attributes: false                         # default false for reward items
 * </pre>
 */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class RewardItems {

    private RewardItems() {
    }

    /** Reads a list of item entries (YAML list of maps) at {@code path}. Invalid entries are logged and skipped. */
    public static List<ItemStack> parseList(ConfigurationSection parent, String path, Logger log) {
        List<ItemStack> out = new ArrayList<>();
        if (parent == null) {
            return out;
        }
        int index = 0;
        for (Map<?, ?> map : parent.getMapList(path)) {
            ConfigurationSection s = new MemoryConfiguration().createSection("item", map);
            ItemStack item = parse(s, log, parent.getCurrentPath() + "." + path + "[" + index + "]");
            if (item != null) {
                out.add(item);
            }
            index++;
        }
        return out;
    }

    public static ItemStack parse(ConfigurationSection s, Logger log, String where) {
        String serialized = s.getString("serialized");
        if (serialized != null && !serialized.isBlank()) {
            try {
                ItemStack item = ItemSerializer.fromBase64(serialized);
                if (s.contains("amount")) {
                    item.setAmount(Math.max(1, s.getInt("amount")));
                }
                return item;
            } catch (RuntimeException e) {
                log.warning("Could not read the saved item at " + where + ": " + e.getMessage());
                return null;
            }
        }
        String ref = s.getString("item");
        if (ref != null && !ref.isBlank()) {
            if (!ref.contains(":")) {
                log.warning("Custom item at " + where + " needs a namespace, e.g. nexus:" + ref);
                return null;
            }
            ItemStack display = s.contains("material") && ItemParser.parseMaterial(s.getString("material")) != null
                    ? ItemParser.builder(s, Placeholders.create()).build() : null;
            // Made when given: item plugins such as ItemsAdder load their items after the server starts.
            return dev.nexus.core.item.CustomItemService.reference(ref.trim(), Math.max(1, s.getInt("amount", 1)), display);
        }
        if (ItemParser.parseMaterial(s.getString("material", "")) == null) {
            log.warning("Unknown or missing material at " + where + ": " + s.getString("material"));
            return null;
        }
        ItemStack item = ItemParser.builder(s, Placeholders.create())
                .hideAttributes(s.getBoolean("hide-attributes", false))
                .build();
        item.setAmount(Math.max(1, Math.min(item.getMaxStackSize() * 36, s.getInt("amount", 1))));
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }
        ConfigurationSection ench = s.getConfigurationSection("enchantments");
        if (ench != null) {
            for (String key : ench.getKeys(false)) {
                Enchantment e = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(key.toLowerCase(Locale.ROOT).replace('-', '_')));
                if (e == null) {
                    log.warning("Unknown enchantment '" + key + "' at " + where);
                    continue;
                }
                meta.addEnchant(e, Math.max(1, ench.getInt(key, 1)), true);
            }
        }
        if (s.getBoolean("unbreakable", false)) {
            meta.setUnbreakable(true);
        }
        item.setItemMeta(meta);
        return item;
    }

    /** Writes items as {@code serialized} entries, the format {@link #parseList} reads back exactly. */
    public static void writeList(ConfigurationSection parent, String path, List<ItemStack> items) {
        List<Map<String, Object>> list = new ArrayList<>();
        for (ItemStack item : items) {
            if (item != null && !item.getType().isAir()) {
                list.add(Map.of("serialized", ItemSerializer.toBase64(item)));
            }
        }
        parent.set(path, list);
    }
}
