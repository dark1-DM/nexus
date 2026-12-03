package dev.nexus.menus;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.message.Placeholders;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;

/**
 * Lets a player choose an item icon (for a home, warp, ...). Layout and the list of icons come from NexusCore's
 * menus.yml ({@code menus.icon-picker}); a plugin may pass its own section. The current icon is highlighted.
 */
public final class IconPickerMenu extends PaginatedMenu {

    private final MenuTemplate template;
    private final List<Material> icons;
    private final Material current;
    private final BiConsumer<Player, Material> onPick;
    private final Placeholders placeholders;

    private IconPickerMenu(Plugin owner, MenuTemplate template, List<Material> icons, Material current,
                           Placeholders placeholders, BiConsumer<Player, Material> onPick) {
        super(owner, template.title(placeholders), template.rows());
        this.template = template;
        this.icons = icons;
        this.current = current;
        this.onPick = onPick;
        this.placeholders = placeholders;
        template.configure(this);
    }

    /**
     * @param section  menu section, or null for NexusCore's {@code menus.icon-picker}
     * @param current  the icon in use now (highlighted), may be null
     * @param onPick   called on the main thread with the chosen material
     */
    public static IconPickerMenu create(Plugin owner, ConfigurationSection section, Material current,
                                        Placeholders placeholders, BiConsumer<Player, Material> onPick) {
        ConfigurationSection s = section != null ? section : GuiContext.menu("icon-picker");
        if (s == null) {
            throw new IllegalStateException("No icon-picker menu configured in menus.yml");
        }
        List<Material> icons = new ArrayList<>();
        for (String name : s.getStringList("icons")) {
            Material m = ItemParser.parseMaterial(name);
            if (m != null && !icons.contains(m)) {
                icons.add(m);
            }
        }
        return new IconPickerMenu(owner, MenuTemplate.from(s), icons, current,
                placeholders == null ? Placeholders.create() : placeholders, onPick);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (Material material : icons) {
            boolean selected = material == current;
            Placeholders ph = Placeholders.create().addAll(placeholders)
                    .add("icon", pretty(material));
            ItemBuilder builder = template.itemBuilder(selected ? "selected-item" : "icon-item", ph);
            ItemBuilder withMaterial = ItemBuilder.from(builder.build()).hideAttributes(true);
            org.bukkit.inventory.ItemStack stack = ItemBuilder.retype(withMaterial.build(), material);
            if (selected) {
                stack.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
            }
            out.add(MenuItem.of(stack, click -> onPick.accept(click.player(), material)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, placeholders, Map.of());
    }

    /** "DIAMOND_SWORD" -> "Diamond Sword". */
    public static String pretty(Material material) {
        String[] parts = material.name().toLowerCase(Locale.ROOT).split("_");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (!sb.isEmpty()) {
                sb.append(' ');
            }
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString();
    }
}
