package dev.nexus.menus.studio;

import dev.nexus.core.item.ItemParser;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.GuiContext;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.inventory.ItemStack;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Conversions between a button definition in YAML form and the plain maps the editor works with. */
final class StudioItems {

    /** Options the editor can carry over from a plugin's own definition. */
    private static final List<String> COPIED = List.of("material", "amount", "name", "lore", "glow", "custom-model-data",
            "item-model", "tooltip-style", "hide-tooltip", "hide-attributes", "skull-texture", "skull-owner", "action",
            "permission", "sound", "visible-if");

    private StudioItems() {
    }

    /** The editable form of an existing button (presets resolved), or a plain starting button when there is none. */
    static Map<String, Object> editable(ConfigurationSection def, String defaultName) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (def != null) {
            ConfigurationSection resolved = GuiContext.resolve(def);
            for (String key : COPIED) {
                if (!resolved.contains(key)) {
                    continue;
                }
                Object v = resolved.get(key);
                if (key.equals("lore") || key.equals("visible-if")) {
                    v = List.copyOf(resolved.getStringList(key));
                } else if (key.equals("material")) {
                    v = String.valueOf(v).toUpperCase(java.util.Locale.ROOT);
                }
                out.put(key, v);
            }
        }
        if (!out.containsKey("material")) {
            out.put("material", Material.STONE.name());
        }
        if (def == null) {
            out.put("name", defaultName);
        }
        try {
            MenuCustomization.validateItem("button", out);
        } catch (MenuCustomization.Invalid e) {
            // A definition the editor cannot carry over unchanged: start from the parts that are valid.
            Map<String, Object> safe = new LinkedHashMap<>();
            safe.put("material", out.get("material"));
            if (out.get("name") instanceof String s && s.length() <= MenuCustomization.MAX_TEXT) {
                safe.put("name", s);
            }
            return safe;
        }
        return out;
    }

    static ConfigurationSection section(Map<String, Object> item) {
        MemoryConfiguration c = new MemoryConfiguration();
        item.forEach(c::set);
        return c;
    }

    /** The button as a player would see it, or a barrier when the definition cannot be built. */
    static ItemStack stack(Map<String, Object> item, Placeholders ph) {
        ItemStack stack = ItemParser.parse(section(item), ph == null ? Placeholders.create() : ph);
        return stack != null ? stack : new ItemStack(Material.BARRIER);
    }
}
