package dev.nexus.core.item;

import dev.nexus.core.message.Placeholders;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;
import java.util.logging.Logger;

/**
 * Builds GUI items from YAML. Supported keys:
 * <pre>
 * material: DIAMOND            # any item material
 * amount: 1
 * name: "&lt;gold&gt;Title"
 * lore: ["line 1", "line 2"]
 * glow: false
 * custom-model-data: 1001
 * skull-texture: "base64..."   # for PLAYER_HEAD
 * skull-owner: "{player}"      # for PLAYER_HEAD; supports placeholders
 * hide-attributes: true
 * item-model: "myserver:ruby"  # item model component (resource packs)
 * tooltip-style: "myserver:fancy"
 * hide-tooltip: false          # e.g. for filler panes
 * preset: back                 # start from a NexusMenus menus.yml preset, then override keys
 * item: "nexus:ruby_sword"     # start from a custom item (NexusItems, itemsadder:ns:id, mmoitems:TYPE:ID,
 *                              # mythicmobs:Name); falls back to 'material' while it isn't available
 * </pre>
 */
public final class ItemParser {

    private static final Logger LOG = Logger.getLogger("NexusCore");

    private ItemParser() {
    }

    public static ItemBuilder builder(ConfigurationSection input, Placeholders placeholders) {
        ConfigurationSection section = ItemPresets.resolve(input);
        if (section == null) {
            return ItemBuilder.of(Material.BARRIER).name("<red>Missing item config");
        }
        String materialName = section.getString("material", "STONE");
        if (placeholders != null) {
            materialName = placeholders.applyBraces(materialName);
        }
        Material material = parseMaterial(materialName);
        if (material == null) {
            LOG.warning("Unknown material '" + materialName + "' at " + section.getCurrentPath() + "; using BARRIER");
            material = Material.BARRIER;
        }
        ItemStack custom = customBase(section.getString("item"));
        ItemBuilder builder = (custom != null ? ItemBuilder.from(custom) : ItemBuilder.of(material)).amount(section.getInt("amount", 1));
        if (section.contains("name")) {
            builder.name(section.getString("name", ""), placeholders);
        }
        if (section.isList("lore")) {
            builder.lore(section.getStringList("lore"), placeholders);
        }
        if (custom == null || section.contains("glow")) {
            builder.glow(section.getBoolean("glow", false));
        }
        builder.hideAttributes(section.getBoolean("hide-attributes", true));
        builder.itemModel(section.getString("item-model"));
        builder.tooltipStyle(section.getString("tooltip-style"));
        builder.hideTooltip(section.getBoolean("hide-tooltip", false));
        if (section.contains("custom-model-data")) {
            builder.customModelData(section.getInt("custom-model-data"));
        }
        if (material == Material.PLAYER_HEAD) {
            String texture = section.getString("skull-texture");
            String owner = section.getString("skull-owner");
            if (texture != null && !texture.isBlank()) {
                builder.skullTexture(texture);
            } else if (owner != null && !owner.isBlank()) {
                String resolved = placeholders == null ? owner : placeholders.applyBraces(owner);
                // Only resolve owners that are already a plain player name; never trigger a web lookup on main thread.
                if (resolved.matches("[A-Za-z0-9_]{1,16}")) {
                    var online = Bukkit.getPlayerExact(resolved);
                    if (online != null) {
                        builder.skullOwner(online);
                    }
                }
            }
        }
        return builder;
    }

    private static ItemStack customBase(String reference) {
        if (reference == null || reference.isBlank() || !dev.nexus.core.api.Nexus.isAvailable()) {
            return null;
        }
        return dev.nexus.core.api.Nexus.api().customItems().create(reference.trim(), 1);
    }

    public static ItemStack parse(ConfigurationSection section, Placeholders placeholders) {
        return builder(section, placeholders).build();
    }

    /** Items Minecraft renamed, so config files written for an older version keep working. */
    private static final java.util.Map<String, String> RENAMED = java.util.Map.of(
            "CHAIN", "IRON_CHAIN");

    public static Material parseMaterial(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String key = name.trim().toUpperCase(Locale.ROOT);
        Material material = Material.matchMaterial(key);
        if (material == null && RENAMED.containsKey(key)) {
            material = Material.matchMaterial(RENAMED.get(key)); // a name from an older Minecraft version in a kept config
        }
        return material != null && material.isItem() ? material : null;
    }
}
