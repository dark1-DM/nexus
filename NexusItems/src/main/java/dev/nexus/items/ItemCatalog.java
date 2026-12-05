package dev.nexus.items;

import dev.nexus.core.ability.AbilityAction;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.ItemParser;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;
import java.util.regex.Pattern;

/** Items from items.yml with the rarities and categories of config.yml. Invalid entries are logged and skipped. */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class ItemCatalog {

    public static final Pattern ID = Pattern.compile("[a-z0-9_\\-]{1,48}");

    private final Map<String, CustomItem> items = new LinkedHashMap<>();
    private final Map<String, Rarity> rarities = new LinkedHashMap<>();
    private final Map<String, ItemCategory> categories = new LinkedHashMap<>();

    public static ItemCatalog load(ConfigFile itemsFile, ConfigFile config, Logger log) {
        ItemCatalog c = new ItemCatalog();
        ConfigurationSection r = config.getSection("rarities");
        int order = 0;
        if (r != null) {
            for (String id : r.getKeys(false)) {
                ConfigurationSection s = r.getConfigurationSection(id);
                if (s != null) {
                    String key = id.toLowerCase(Locale.ROOT);
                    c.rarities.put(key, new Rarity(key, s.getString("name", id), s.getString("color", ""),
                            s.getString("lore", ""), order++));
                }
            }
        }
        if (c.rarities.isEmpty()) {
            c.rarities.put("common", new Rarity("common", "Common", "", "", 0));
        }
        ConfigurationSection cats = config.getSection("categories");
        order = 0;
        if (cats != null) {
            for (String id : cats.getKeys(false)) {
                ConfigurationSection s = cats.getConfigurationSection(id);
                if (s != null) {
                    Material icon = ItemParser.parseMaterial(s.getString("icon", "CHEST"));
                    String key = id.toLowerCase(Locale.ROOT);
                    c.categories.put(key, new ItemCategory(key, s.getString("name", id), icon == null ? Material.CHEST : icon, order++));
                }
            }
        }
        if (!c.categories.containsKey("misc")) {
            c.categories.put("misc", new ItemCategory("misc", config.getString("default-category-name", "Other"), Material.CHEST, order));
        }
        ConfigurationSection root = itemsFile.getSection("items");
        if (root == null) {
            return c;
        }
        for (String id : root.getKeys(false)) {
            String key = id.toLowerCase(Locale.ROOT);
            ConfigurationSection s = root.getConfigurationSection(id);
            String where = "items.yml items." + id;
            if (s == null || !s.getBoolean("enabled", true)) {
                continue;
            }
            if (!ID.matcher(key).matches()) {
                log.warning(where + ": ids may only use a-z, 0-9, _ and - (max 48); skipped.");
                continue;
            }
            CustomItem item = parse(c, key, s, log, where);
            if (item != null) {
                c.items.put(key, item);
            }
        }
        return c;
    }

    private static CustomItem parse(ItemCatalog c, String id, ConfigurationSection s, Logger log, String where) {
        Material material = ItemParser.parseMaterial(s.getString("material", ""));
        if (material == null || material.isAir()) {
            log.warning(where + ": unknown or missing material '" + s.getString("material") + "'; skipped.");
            return null;
        }
        String rarityId = s.getString("rarity", c.rarities.keySet().iterator().next()).toLowerCase(Locale.ROOT);
        Rarity rarity = c.rarities.get(rarityId);
        if (rarity == null) {
            log.warning(where + ": unknown rarity '" + rarityId + "'; using " + c.rarities.keySet().iterator().next() + ".");
            rarity = c.rarities.values().iterator().next();
        }
        String category = s.getString("category", "misc").toLowerCase(Locale.ROOT);
        if (!c.categories.containsKey(category)) {
            log.warning(where + ": unknown category '" + category + "'; using misc.");
            category = "misc";
        }
        Map<Enchantment, Integer> enchants = new LinkedHashMap<>();
        ConfigurationSection ench = s.getConfigurationSection("enchantments");
        if (ench != null) {
            for (String k : ench.getKeys(false)) {
                Enchantment e = Registry.ENCHANTMENT.get(NamespacedKey.minecraft(k.toLowerCase(Locale.ROOT).replace('-', '_')));
                if (e == null) {
                    log.warning(where + ".enchantments: unknown enchantment '" + k + "'; skipped.");
                } else {
                    enchants.put(e, Math.max(1, ench.getInt(k, 1)));
                }
            }
        }
        Integer maxStack = s.contains("stack-size") ? Math.max(1, Math.min(99, s.getInt("stack-size"))) : null;
        Integer durability = s.contains("durability") ? Math.max(1, s.getInt("durability")) : null;
        if (durability != null && maxStack != null && maxStack > 1) {
            log.warning(where + ": items with durability can't stack; stack-size ignored.");
            maxStack = null;
        }
        return new CustomItem(id, material, s.getString("name", id), s.getStringList("lore"), rarity, category,
                blankToNull(s.getString("item-model")), s.contains("custom-model-data") ? s.getInt("custom-model-data") : null,
                s.getBoolean("glow", false), s.getBoolean("unbreakable", false), maxStack, durability, Map.copyOf(enchants),
                attributes(s.getConfigurationSection("attributes"), log, where + ".attributes"),
                abilities(s.getConfigurationSection("abilities"), log, where + ".abilities"),
                effects(s.getMapList("effects"), log, where + ".effects"),
                restrictions(s.getConfigurationSection("restrictions")),
                s.getBoolean("vanilla-crafting", false), s.getBoolean("placeable", false),
                Integer.toHexString(String.valueOf(s.getValues(true)).hashCode() * 31 + rarity.hashCode()));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    public static Attribute attribute(String name) {
        if (name == null) {
            return null;
        }
        NamespacedKey key = NamespacedKey.fromString(name.trim().toLowerCase(Locale.ROOT).replace('-', '_'));
        return key == null ? null : Registry.ATTRIBUTE.get(key);
    }

    public static EquipmentSlotGroup slot(String name) {
        return name == null ? null : EquipmentSlotGroup.getByName(name.trim().toLowerCase(Locale.ROOT).replace('_', ' ').replace(' ', '_'));
    }

    /**
     * {@code name: 4} (adds 4 in the item's usual slot), {@code name: "10%"} (adds 10 % of the total) or
     * {@code name: {amount, operation: number|scalar|multiply, slot}}.
     */
    static List<CustomItem.ItemAttribute> attributes(ConfigurationSection sec, Logger log, String where) {
        List<CustomItem.ItemAttribute> out = new ArrayList<>();
        if (sec == null) {
            return out;
        }
        for (String name : sec.getKeys(false)) {
            CustomItem.ItemAttribute a = attribute(name, sec.get(name), log, where + "." + name);
            if (a != null) {
                out.add(a);
            }
        }
        return List.copyOf(out);
    }

    public static CustomItem.ItemAttribute attribute(String name, Object raw, Logger log, String where) {
        Attribute attribute = attribute(name);
        if (attribute == null) {
            log.warning(where + ": unknown attribute '" + name + "'; skipped.");
            return null;
        }
        double amount;
        AttributeModifier.Operation op = AttributeModifier.Operation.ADD_NUMBER;
        EquipmentSlotGroup slot = EquipmentSlotGroup.ANY;
        String slotName = null;
        Object value = raw;
        if (raw instanceof Map<?, ?> map) {
            raw = new org.bukkit.configuration.MemoryConfiguration().createSection("a", map);
        }
        if (raw instanceof ConfigurationSection m) {
            value = m.get("amount");
            String o = m.getString("operation", "number").toLowerCase(Locale.ROOT);
            op = switch (o) {
                case "scalar", "percent" -> AttributeModifier.Operation.ADD_SCALAR;
                case "multiply" -> AttributeModifier.Operation.MULTIPLY_SCALAR_1;
                default -> AttributeModifier.Operation.ADD_NUMBER;
            };
            slotName = m.getString("slot");
        }
        if (value instanceof Number n) {
            amount = n.doubleValue();
        } else if (value instanceof String text && text.trim().endsWith("%")) {
            try {
                amount = Double.parseDouble(text.trim().substring(0, text.trim().length() - 1)) / 100.0;
                op = AttributeModifier.Operation.ADD_SCALAR;
            } catch (NumberFormatException e) {
                log.warning(where + ": '" + text + "' is not a percentage; skipped.");
                return null;
            }
        } else {
            log.warning(where + ": needs a number, a percentage or {amount, operation, slot}; skipped.");
            return null;
        }
        if (!Double.isFinite(amount)) {
            return null;
        }
        if (slotName != null) {
            slot = slot(slotName);
            if (slot == null) {
                log.warning(where + ": unknown slot '" + slotName + "' (mainhand, offhand, hand, head, chest, legs, feet, armor, any); skipped.");
                return null;
            }
        }
        return new CustomItem.ItemAttribute(attribute, amount, op, slot);
    }

    static List<CustomItem.ItemAbility> abilities(ConfigurationSection sec, Logger log, String where) {
        List<CustomItem.ItemAbility> out = new ArrayList<>();
        if (sec == null) {
            return out;
        }
        for (String id : sec.getKeys(false)) {
            ConfigurationSection a = sec.getConfigurationSection(id);
            String w = where + "." + id;
            if (a == null) {
                continue;
            }
            CustomItem.Trigger trigger;
            try {
                trigger = CustomItem.Trigger.valueOf(a.getString("trigger", "RIGHT_CLICK").trim().toUpperCase(Locale.ROOT).replace(' ', '_'));
            } catch (IllegalArgumentException e) {
                log.warning(w + ": unknown trigger '" + a.getString("trigger") + "'; skipped.");
                continue;
            }
            AbilityAction action = AbilityAction.parse(a, log, w);
            if (action == null) {
                continue;
            }
            out.add(new CustomItem.ItemAbility(id.toLowerCase(Locale.ROOT), a.getString("name", id), a.getStringList("description"),
                    trigger, action, Math.max(0, a.getInt("cooldown", 0)), Math.max(0, Math.min(100, a.getDouble("chance", 100)))));
        }
        return List.copyOf(out);
    }

    static List<CustomItem.HeldEffect> effects(List<Map<?, ?>> list, Logger log, String where) {
        List<CustomItem.HeldEffect> out = new ArrayList<>();
        for (Map<?, ?> m : list) {
            PotionEffectType t = AbilityAction.effect(String.valueOf(m.get("effect")));
            if (t == null) {
                log.warning(where + ": unknown effect '" + m.get("effect") + "'; skipped.");
                continue;
            }
            CustomItem.Where w;
            try {
                w = CustomItem.Where.valueOf(String.valueOf(m.get("where") == null ? "HAND" : m.get("where")).toUpperCase(Locale.ROOT).replace(' ', '_'));
            } catch (IllegalArgumentException e) {
                log.warning(where + ": unknown 'where' " + m.get("where") + " (main_hand, off_hand, hand, worn); skipped.");
                continue;
            }
            out.add(new CustomItem.HeldEffect(t, m.get("amplifier") instanceof Number n ? n.intValue() : 0, w));
        }
        return List.copyOf(out);
    }

    static CustomItem.Restrictions restrictions(ConfigurationSection s) {
        if (s == null) {
            return CustomItem.Restrictions.NONE;
        }
        Set<String> worlds = new HashSet<>(s.getStringList("worlds"));
        Set<String> origins = new HashSet<>();
        s.getStringList("origins").forEach(o -> origins.add(o.toLowerCase(Locale.ROOT)));
        return new CustomItem.Restrictions(s.getString("permission", ""), Set.copyOf(worlds), Math.max(0, s.getInt("min-level", 0)),
                Set.copyOf(origins));
    }

    public CustomItem get(String id) {
        return id == null ? null : items.get(id.toLowerCase(Locale.ROOT));
    }

    public Collection<CustomItem> all() {
        return items.values();
    }

    public List<String> ids() {
        return new ArrayList<>(items.keySet());
    }

    public int size() {
        return items.size();
    }

    public Collection<Rarity> rarities() {
        return rarities.values();
    }

    public Rarity rarity(String id) {
        return id == null ? null : rarities.get(id.toLowerCase(Locale.ROOT));
    }

    public Collection<ItemCategory> categories() {
        return categories.values();
    }

    public ItemCategory category(String id) {
        return id == null ? null : categories.get(id.toLowerCase(Locale.ROOT));
    }

    public List<CustomItem> inCategory(String category) {
        List<CustomItem> out = new ArrayList<>();
        for (CustomItem i : items.values()) {
            if (i.category().equals(category)) {
                out.add(i);
            }
        }
        return out;
    }
}
