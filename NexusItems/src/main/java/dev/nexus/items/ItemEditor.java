package dev.nexus.items;

import dev.nexus.core.config.ConfigFile;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;

/**
 * Changes items.yml from in-game (the item editor menus and /nitems create). Every change is checked, saved at once and
 * the items and recipes are rebuilt; items players already hold are refreshed when they next hold them or join.
 */
@SuppressWarnings({"deprecation", "removal"}) // upstream API (Bukkit/Vault/JDA) that has no replacement on all supported versions
public final class ItemEditor {

    public static final String PERMISSION = "nexusitems.admin.edit";

    private final NexusItems plugin;

    public ItemEditor(NexusItems plugin) {
        this.plugin = plugin;
    }

    private ConfigFile file() {
        return plugin.itemsFile();
    }

    private void commit() {
        file().save();
        plugin.rebuild();
    }

    private static String path(String id) {
        return "items." + id.toLowerCase(Locale.ROOT);
    }

    public boolean exists(String id) {
        return id != null && file().getSection(path(id)) != null;
    }

    public List<String> ids() {
        ConfigurationSection s = file().getSection("items");
        return s == null ? List.of() : new ArrayList<>(s.getKeys(false));
    }

    private static boolean validId(String key) {
        return key != null && ItemCatalog.ID.matcher(key).matches();
    }

    public boolean create(String id, Material material) {
        String key = id == null ? null : id.toLowerCase(Locale.ROOT);
        if (!validId(key) || exists(key) || material == null || !material.isItem() || material.isAir()) {
            return false;
        }
        String base = path(key);
        file().set(base + ".material", material.name());
        file().set(base + ".name", Character.toUpperCase(key.charAt(0)) + key.substring(1).replace('_', ' '));
        file().set(base + ".rarity", plugin.catalog().rarities().iterator().next().id());
        file().set(base + ".category", "misc");
        file().set(base + ".lore", List.of());
        commit();
        return true;
    }

    /** A new item copied from a held item: material, name, lore, model and enchantments. */
    public boolean createFrom(String id, ItemStack stack) {
        if (stack == null || stack.getType().isAir() || !create(id, stack.getType())) {
            return false;
        }
        String base = path(id);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            MiniMessage mm = MiniMessage.miniMessage();
            if (meta.hasDisplayName()) {
                file().set(base + ".name", mm.serialize(meta.displayName()));
            }
            if (meta.hasLore()) {
                List<String> lore = new ArrayList<>();
                meta.lore().forEach(l -> lore.add(mm.serialize(l)));
                file().set(base + ".lore", lore);
            }
            if (meta.hasCustomModelData()) {
                file().set(base + ".custom-model-data", meta.getCustomModelData());
            }
            if (meta.hasItemModel()) {
                file().set(base + ".item-model", meta.getItemModel().toString());
            }
            meta.getEnchants().forEach((e, lv) -> file().set(base + ".enchantments." + e.getKey().getKey(), lv));
            if (meta.isUnbreakable()) {
                file().set(base + ".unbreakable", true);
            }
        }
        commit();
        return true;
    }

    public boolean delete(String id) {
        if (!exists(id)) {
            return false;
        }
        file().set(path(id), null);
        commit();
        return true;
    }

    public boolean isEnabled(String id) {
        return exists(id) && file().raw().getBoolean(path(id) + ".enabled", true);
    }

    public boolean setEnabled(String id, boolean on) {
        return set(id, "enabled", on);
    }

    private boolean set(String id, String key, Object value) {
        if (!exists(id)) {
            return false;
        }
        file().set(path(id) + "." + key, value);
        commit();
        return true;
    }

    public String get(String id, String key, String def) {
        return file().raw().getString(path(id) + "." + key, def);
    }

    public boolean setName(String id, String name) {
        return name != null && !name.isBlank() && name.length() <= 256 && set(id, "name", name);
    }

    public boolean setMaterial(String id, Material m) {
        return m != null && m.isItem() && !m.isAir() && set(id, "material", m.name());
    }

    public boolean setRarity(String id, String rarity) {
        Rarity r = plugin.catalog().rarity(rarity);
        return r != null && set(id, "rarity", r.id());
    }

    public boolean setCategory(String id, String category) {
        ItemCategory c = plugin.catalog().category(category);
        return c != null && set(id, "category", c.id());
    }

    public List<String> lore(String id) {
        return file().raw().getStringList(path(id) + ".lore");
    }

    public boolean addLore(String id, String line) {
        if (!exists(id) || line == null || line.length() > 256) {
            return false;
        }
        List<String> lore = new ArrayList<>(lore(id));
        if (lore.size() >= 30) {
            return false;
        }
        lore.add(line);
        return set(id, "lore", lore);
    }

    public boolean clearLore(String id) {
        return set(id, "lore", List.of());
    }

    /** A number sets custom-model-data, a key ("myserver:ruby") sets item-model, "none" clears both. */
    public boolean setModel(String id, String value) {
        if (!exists(id) || value == null) {
            return false;
        }
        String v = value.trim();
        if (v.equalsIgnoreCase("none")) {
            file().set(path(id) + ".custom-model-data", null);
            file().set(path(id) + ".item-model", null);
            commit();
            return true;
        }
        try {
            return set(id, "custom-model-data", Integer.parseInt(v));
        } catch (NumberFormatException e) {
            NamespacedKey key = NamespacedKey.fromString(v.toLowerCase(Locale.ROOT));
            return key != null && set(id, "item-model", key.toString());
        }
    }

    public boolean toggle(String id, String flag) {
        if (!List.of("glow", "unbreakable", "placeable", "vanilla-crafting").contains(flag) || !exists(id)) {
            return false;
        }
        return set(id, flag, !file().raw().getBoolean(path(id) + "." + flag, false));
    }

    public boolean flag(String id, String flag) {
        return file().raw().getBoolean(path(id) + "." + flag, false);
    }

    public boolean setPermission(String id, String permission) {
        if (permission == null || !permission.matches("[A-Za-z0-9_.\\-]*|none")) {
            return false;
        }
        return set(id, "restrictions.permission", permission.equals("none") ? "" : permission);
    }

    public boolean setMinLevel(String id, int level) {
        return level >= 0 && level <= 10_000 && set(id, "restrictions.min-level", level);
    }

    public List<String> attributes(String id) {
        ConfigurationSection s = file().getSection(path(id) + ".attributes");
        return s == null ? List.of() : new ArrayList<>(s.getKeys(false));
    }

    public Object attributeValue(String id, String attribute) {
        Object v = file().raw().get(path(id) + ".attributes." + attribute);
        return v instanceof ConfigurationSection s ? s.getValues(false) : v;
    }

    /** "name value [slot]": value is a number or a percentage; slot is mainhand, offhand, head, chest, legs, feet, armor... */
    public boolean setAttribute(String id, String text) {
        if (!exists(id) || text == null) {
            return false;
        }
        String[] parts = text.trim().split("\\s+");
        if (parts.length < 2 || parts.length > 3) {
            return false;
        }
        String name = parts[0].toLowerCase(Locale.ROOT).replace('-', '_');
        Object amount;
        if (parts[1].endsWith("%")) {
            amount = parts[1];
        } else {
            try {
                double d = Double.parseDouble(parts[1]);
                if (!Double.isFinite(d)) {
                    return false;
                }
                amount = d;
            } catch (NumberFormatException e) {
                return false;
            }
        }
        Object value = amount;
        if (parts.length == 3) {
            org.bukkit.configuration.MemoryConfiguration m = new org.bukkit.configuration.MemoryConfiguration();
            ConfigurationSection sec = m.createSection("a");
            if (amount instanceof String pct) {
                sec.set("amount", Double.parseDouble(pct.substring(0, pct.length() - 1)) / 100.0);
                sec.set("operation", "scalar");
            } else {
                sec.set("amount", amount);
            }
            sec.set("slot", parts[2].toLowerCase(Locale.ROOT));
            value = sec;
        }
        Logger quiet = Logger.getAnonymousLogger();
        quiet.setUseParentHandlers(false);
        if (ItemCatalog.attribute(name, value, quiet, "editor") == null) {
            return false;
        }
        if (value instanceof ConfigurationSection s) {
            file().raw().createSection(path(id) + ".attributes." + name, s.getValues(false));
        } else {
            file().set(path(id) + ".attributes." + name, value);
        }
        commit();
        return true;
    }

    public boolean removeAttribute(String id, String attribute) {
        if (!exists(id) || file().raw().get(path(id) + ".attributes." + attribute) == null) {
            return false;
        }
        file().set(path(id) + ".attributes." + attribute, null);
        commit();
        return true;
    }

    public List<String> abilities(String id) {
        ConfigurationSection s = file().getSection(path(id) + ".abilities");
        return s == null ? List.of() : new ArrayList<>(s.getKeys(false));
    }

    /** key: cooldown (seconds, 0+) or chance (1-100). */
    public boolean setAbilityNumber(String id, String ability, String key, double value) {
        if (!exists(id) || !abilities(id).contains(ability)) {
            return false;
        }
        boolean ok = switch (key) {
            case "cooldown" -> value >= 0 && value <= 1_000_000;
            case "chance" -> value > 0 && value <= 100;
            default -> false;
        };
        if (!ok) {
            return false;
        }
        Object v = key.equals("cooldown") ? (Object) (int) value : (Object) value;
        return set(id, "abilities." + ability + "." + key, v);
    }
}
