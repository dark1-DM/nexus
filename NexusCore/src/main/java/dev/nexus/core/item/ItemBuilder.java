package dev.nexus.core.item;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.destroystokyo.paper.profile.ProfileProperty;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Fluent builder for GUI items. Names and lore accept MiniMessage, hex and legacy codes and
 * are non-italic by default.
 */
@dev.nexus.core.api.ApiStatus.Stable
public final class ItemBuilder {

    private final ItemStack item;
    private Component name;
    private final List<Component> lore = new ArrayList<>();
    private boolean glow;
    private boolean hideAttributes = true;
    private Integer customModelData;
    private OfflinePlayer skullOwner;
    private String skullTexture;
    private String itemModel;
    private String tooltipStyle;
    private boolean hideTooltip;

    private ItemBuilder(ItemStack item) {
        this.item = item;
    }

    public static ItemBuilder of(Material material) {
        return new ItemBuilder(new ItemStack(material == null || !material.isItem() ? Material.BARRIER : material));
    }

    /** Starts from a copy of an existing item (keeps its meta). */
    public static ItemBuilder from(ItemStack stack) {
        ItemBuilder builder = new ItemBuilder(stack.clone());
        ItemMeta meta = builder.item.getItemMeta();
        if (meta != null) {
            if (meta.hasDisplayName()) {
                builder.name = meta.displayName();
            }
            List<Component> existing = meta.lore();
            if (existing != null) {
                builder.lore.addAll(existing);
            }
        }
        builder.hideAttributes = false;
        return builder;
    }

    public ItemBuilder amount(int amount) {
        item.setAmount(Math.max(1, Math.min(amount, item.getMaxStackSize())));
        return this;
    }

    public ItemBuilder name(Component component) {
        this.name = component;
        return this;
    }

    public ItemBuilder name(String text, Placeholders placeholders) {
        this.name = itemText(applyBraces(text, placeholders), placeholders, null);
        return this;
    }

    public ItemBuilder name(String text) {
        return name(text, null);
    }

    public ItemBuilder lore(List<String> lines, Placeholders placeholders) {
        this.lore.clear();
        return addLore(lines, placeholders);
    }

    public ItemBuilder addLore(List<String> lines, Placeholders placeholders) {
        TagResolver[] r = null;
        for (String line : lines) {
            String text = applyBraces(line, placeholders);
            if (placeholders != null && placeholders.usedIn(text) && r == null) {
                r = resolvers(placeholders);
            }
            this.lore.add(itemText(text, placeholders, r));
        }
        return this;
    }

    public ItemBuilder lore(String... lines) {
        return lore(List.of(lines), null);
    }

    public ItemBuilder loreComponents(List<Component> lines) {
        this.lore.clear();
        this.lore.addAll(lines);
        return this;
    }

    public ItemBuilder addLoreComponent(Component line) {
        this.lore.add(line);
        return this;
    }

    public ItemBuilder glow(boolean glow) {
        this.glow = glow;
        return this;
    }

    public ItemBuilder hideAttributes(boolean hide) {
        this.hideAttributes = hide;
        return this;
    }

    public ItemBuilder customModelData(Integer data) {
        this.customModelData = data;
        return this;
    }

    /** Item model component, e.g. {@code minecraft:diamond} or a resource-pack model {@code myserver:ruby}. */
    public ItemBuilder itemModel(String key) {
        this.itemModel = key;
        return this;
    }

    public ItemBuilder tooltipStyle(String key) {
        this.tooltipStyle = key;
        return this;
    }

    /** Hides the tooltip entirely (useful for decorative filler panes). */
    public ItemBuilder hideTooltip(boolean hide) {
        this.hideTooltip = hide;
        return this;
    }

    public ItemBuilder skullOwner(OfflinePlayer owner) {
        this.skullOwner = owner;
        return this;
    }

    /** Base64 texture value (as used on head database sites). */
    public ItemBuilder skullTexture(String base64) {
        this.skullTexture = base64;
        return this;
    }

    /**
     * Returns a copy of {@code source} with another material, keeping its name, lore, glint, model and tooltip
     * settings even when the new material uses a different kind of item meta (e.g. chests, banners, heads).
     * Used for menu entries whose icon comes from data (a home's or warp's icon) while the text comes from YAML.
     */
    @SuppressWarnings("deprecation")
    public static ItemStack retype(ItemStack source, Material material) {
        if (source == null || material == null || source.getType() == material || !material.isItem()) {
            return source;
        }
        ItemStack out = source.withType(material);
        ItemMeta src = source.getItemMeta();
        if (src == null) {
            return out;
        }
        out.editMeta(meta -> {
            if (src.hasDisplayName()) {
                meta.displayName(src.displayName());
            }
            if (src.hasLore()) {
                meta.lore(src.lore());
            }
            if (src.hasEnchantmentGlintOverride()) {
                meta.setEnchantmentGlintOverride(src.getEnchantmentGlintOverride());
            }
            if (src.hasCustomModelData()) {
                meta.setCustomModelData(src.getCustomModelData());
            }
            if (src.hasItemModel()) {
                meta.setItemModel(src.getItemModel());
            }
            if (src.hasTooltipStyle()) {
                meta.setTooltipStyle(src.getTooltipStyle());
            }
            if (src.isHideTooltip()) {
                meta.setHideTooltip(true);
            }
            meta.addItemFlags(src.getItemFlags().toArray(new ItemFlag[0]));
        });
        return out;
    }

    @SuppressWarnings("deprecation")
    public ItemStack build() {
        ItemStack result = item.clone();
        ItemMeta meta = result.getItemMeta();
        if (meta == null) {
            return result;
        }
        if (name != null) {
            meta.displayName(name);
        }
        if (!lore.isEmpty()) {
            meta.lore(new ArrayList<>(lore));
        }
        if (glow) {
            meta.setEnchantmentGlintOverride(true);
        }
        if (customModelData != null) {
            meta.setCustomModelData(customModelData);
        }
        if (itemModel != null && !itemModel.isBlank()) {
            org.bukkit.NamespacedKey key = org.bukkit.NamespacedKey.fromString(itemModel.trim().toLowerCase(java.util.Locale.ROOT));
            if (key != null) {
                meta.setItemModel(key);
            }
        }
        if (tooltipStyle != null && !tooltipStyle.isBlank()) {
            org.bukkit.NamespacedKey key = org.bukkit.NamespacedKey.fromString(tooltipStyle.trim().toLowerCase(java.util.Locale.ROOT));
            if (key != null) {
                meta.setTooltipStyle(key);
            }
        }
        if (hideTooltip) {
            meta.setHideTooltip(true);
        }
        if (hideAttributes) {
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ENCHANTS, ItemFlag.HIDE_ADDITIONAL_TOOLTIP,
                    ItemFlag.HIDE_UNBREAKABLE, ItemFlag.HIDE_DYE, ItemFlag.HIDE_ARMOR_TRIM);
        }
        if (meta instanceof SkullMeta skull) {
            if (skullTexture != null && !skullTexture.isBlank()) {
                PlayerProfile profile = Bukkit.createProfile(UUID.nameUUIDFromBytes(skullTexture.getBytes()), null);
                profile.setProperty(new ProfileProperty("textures", skullTexture));
                skull.setPlayerProfile(profile);
            } else if (skullOwner != null) {
                skull.setOwningPlayer(skullOwner);
            }
        }
        result.setItemMeta(meta);
        return result;
    }


    /** Static text comes from the parse cache; text that uses a placeholder is parsed with it. */
    private static net.kyori.adventure.text.Component itemText(String text, Placeholders placeholders, TagResolver[] r) {
        if (placeholders == null || !placeholders.usedIn(text)) {
            return TextFormatter.parseItemCached(text);
        }
        String inlined = placeholders.inline(text);
        if (inlined != null) {
            return TextFormatter.parseItemCached(inlined);
        }
        return TextFormatter.parseItem(text, r != null ? r : resolvers(placeholders));
    }

    private static String applyBraces(String text, Placeholders placeholders) {
        return placeholders == null ? text : placeholders.applyBraces(text);
    }

    private static TagResolver[] resolvers(Placeholders placeholders) {
        return placeholders == null ? new TagResolver[0] : placeholders.toResolvers();
    }
}
