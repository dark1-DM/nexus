package dev.nexus.items;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Makes item stacks from {@link CustomItem}s and reads them back. A custom item is recognised only by its
 * {@code nexusitems:id} data, never by name or lore, so renamed items keep working and look-alikes don't.
 */
public final class ItemFactory {

    private final NexusItems plugin;
    private final NamespacedKey idKey;
    private final NamespacedKey versionKey;
    private final NamespacedKey revisionKey;

    public ItemFactory(NexusItems plugin) {
        this.plugin = plugin;
        this.idKey = new NamespacedKey(plugin, "id");
        this.versionKey = new NamespacedKey(plugin, "version");
        this.revisionKey = new NamespacedKey(plugin, "revision");
    }

    private ConfigFile cfg() {
        return plugin.settingsFile();
    }

    public ItemStack create(CustomItem item, int amount) {
        Placeholders ph = Placeholders.create().parsed("name", item.name()).parsed("rarity", item.rarity().name())
                .parsed("rarity_color", item.rarity().color());
        ItemBuilder b = ItemBuilder.of(item.material())
                .name(cfg().getString("display.name", "<rarity_color><name>"), ph)
                .loreComponents(lore(item))
                .glow(item.glow())
                .hideAttributes(false)
                .customModelData(item.customModelData())
                .itemModel(item.itemModel());
        ItemStack stack = b.build();
        ItemMeta meta = stack.getItemMeta();
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(idKey, PersistentDataType.STRING, item.id());
        pdc.set(versionKey, PersistentDataType.STRING, item.version());
        pdc.set(revisionKey, PersistentDataType.INTEGER, plugin.versions() == null ? 1 : plugin.versions().revision(item.id()));
        item.enchantments().forEach((e, lv) -> meta.addEnchant(e, lv, true));
        int n = 0;
        for (CustomItem.ItemAttribute a : item.attributes()) {
            NamespacedKey key = new NamespacedKey(plugin, item.id() + "_" + a.attribute().getKey().getKey() + "_" + n++);
            meta.addAttributeModifier(a.attribute(), new AttributeModifier(key, a.amount(), a.operation(), a.slot()));
        }
        if (item.unbreakable()) {
            meta.setUnbreakable(true);
        }
        if (item.maxStack() != null) {
            meta.setMaxStackSize(item.maxStack());
        }
        if (item.maxDurability() != null && meta instanceof Damageable d) {
            d.setMaxDamage(item.maxDurability());
        }
        if (cfg().getBoolean("display.hide-vanilla-attributes", false)) {
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
        }
        stack.setItemMeta(meta);
        stack.setAmount(Math.max(1, Math.min(stack.getMaxStackSize(), amount)));
        return stack;
    }

    private Component line(String path, String def, Placeholders ph) {
        return TextFormatter.parseItem(cfg().getString(path, def), ph.toResolvers());
    }

    /** The lore: own lore, abilities, effects, restrictions and the rarity line, formatted as config.yml says. */
    public List<Component> lore(CustomItem item) {
        List<Component> out = new ArrayList<>();
        for (String l : item.lore()) {
            out.add(TextFormatter.parseItem(l));
        }
        List<Component> extra = new ArrayList<>();
        for (CustomItem.ItemAbility a : item.abilities()) {
            Placeholders ph = Placeholders.create().parsed("ability", a.name())
                    .parsed("trigger", cfg().getString("display.triggers." + a.trigger().name().toLowerCase(Locale.ROOT), a.trigger().name()))
                    .add("cooldown", a.cooldownSeconds()).add("chance", format(a.chance()));
            extra.add(line("display.ability", "<#FFB86B>✦ <ability> <dark_gray>(<trigger>)", ph));
            for (String d : a.description()) {
                extra.add(line("display.ability-description", "<gray>  <line>", Placeholders.create().parsed("line", d)));
            }
            if (a.cooldownSeconds() > 0) {
                extra.add(line("display.ability-cooldown", "<dark_gray>  Cooldown: <cooldown>s", ph));
            }
            if (a.chance() < 100) {
                extra.add(line("display.ability-chance", "<dark_gray>  Chance: <chance>%", ph));
            }
        }
        for (CustomItem.HeldEffect e : item.effects()) {
            Placeholders ph = Placeholders.create().add("effect", pretty(e.effect().getKey().getKey()))
                    .add("level", roman(e.amplifier() + 1))
                    .parsed("where", cfg().getString("display.where." + e.where().name().toLowerCase(Locale.ROOT), e.where().name()));
            extra.add(line("display.effect", "<#5CE1A0>◆ <effect> <level> <dark_gray>(<where>)", ph));
        }
        CustomItem.Restrictions r = item.restrictions();
        if (!r.origins().isEmpty()) {
            extra.add(line("display.only-origins", "<#FF5C7A>Only for: <origins>",
                    Placeholders.of("origins", pretty(String.join(", ", new java.util.TreeSet<>(r.origins()))))));
        }
        if (r.minLevel() > 0) {
            extra.add(line("display.min-level", "<#FF5C7A>Needs level <level>", Placeholders.of("level", r.minLevel())));
        }
        if (!extra.isEmpty()) {
            if (!out.isEmpty()) {
                out.add(Component.empty());
            }
            out.addAll(extra);
        }
        if (!item.rarity().loreLine().isBlank()) {
            out.add(Component.empty());
            out.add(TextFormatter.parseItem(item.rarity().loreLine()));
        }
        return out;
    }

    private static String format(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    static String pretty(String key) {
        StringBuilder sb = new StringBuilder();
        for (String part : key.replace('_', ' ').split(" ")) {
            if (!part.isEmpty()) {
                sb.append(sb.isEmpty() ? "" : " ").append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
            }
        }
        return sb.toString();
    }

    private static String roman(int n) {
        return switch (n) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            default -> String.valueOf(n);
        };
    }

    /** The NexusItems id of a stack, or null. */
    public String idOf(ItemStack stack) {
        if (stack == null || stack.getType().isAir() || !stack.hasItemMeta()) {
            return null;
        }
        return stack.getItemMeta().getPersistentDataContainer().get(idKey, PersistentDataType.STRING);
    }

    /** The definition of a stack, or null (also for items whose definition was deleted). */
    public CustomItem itemOf(ItemStack stack) {
        String id = idOf(stack);
        return id == null ? null : plugin.catalog().get(id);
    }

    /** The revision a stack was made at (0 for stacks from before revisions existed). */
    public int revisionOf(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) {
            return 0;
        }
        Integer r = stack.getItemMeta().getPersistentDataContainer().get(revisionKey, PersistentDataType.INTEGER);
        return r == null ? 0 : r;
    }

    /** The stack refreshed when it is outdated, otherwise null (not a custom item or already current). */
    public ItemStack refreshed(ItemStack stack) {
        CustomItem item = itemOf(stack);
        return item != null && isOutdated(stack, item) ? refresh(stack, item) : null;
    }

    public boolean isOutdated(ItemStack stack, CustomItem item) {
        String v = stack.getItemMeta().getPersistentDataContainer().get(versionKey, PersistentDataType.STRING);
        return !item.version().equals(v);
    }

    /**
     * A fresh stack of the current definition that keeps what the player owns: amount, damage, extra or higher
     * enchantments (from enchanting or anvils) and an anvil name when {@code updates.keep-renames} is on.
     */
    public ItemStack refresh(ItemStack old, CustomItem item) {
        ItemStack fresh = create(item, 1);
        fresh.setAmount(old.getAmount());
        ItemMeta oldMeta = old.getItemMeta();
        ItemMeta meta = fresh.getItemMeta();
        if (oldMeta instanceof Damageable od && meta instanceof Damageable nd && od.hasDamage()) {
            nd.setDamage(od.getDamage());
        }
        for (Map.Entry<org.bukkit.enchantments.Enchantment, Integer> e : oldMeta.getEnchants().entrySet()) {
            if (meta.getEnchantLevel(e.getKey()) < e.getValue()) {
                meta.addEnchant(e.getKey(), e.getValue(), true);
            }
        }
        String renamed = oldMeta.getPersistentDataContainer().get(new NamespacedKey(plugin, "renamed"), PersistentDataType.STRING);
        if (renamed != null && cfg().getBoolean("updates.keep-renames", true) && oldMeta.hasDisplayName()) {
            meta.displayName(oldMeta.displayName());
            meta.getPersistentDataContainer().set(new NamespacedKey(plugin, "renamed"), PersistentDataType.STRING, "1");
        }
        copyForeignData(oldMeta, meta);
        fresh.setItemMeta(meta);
        plugin.getServer().getPluginManager().callEvent(new dev.nexus.items.event.ItemRefreshedEvent(item, fresh));
        return fresh;
    }

    /** Keeps what other plugins stored on the stack (upgrade levels, sockets, enchantments); this plugin's own keys are rebuilt. */
    private void copyForeignData(ItemMeta from, ItemMeta to) {
        PersistentDataContainer source = from.getPersistentDataContainer();
        PersistentDataContainer target = to.getPersistentDataContainer();
        for (NamespacedKey key : source.getKeys()) {
            if (key.getNamespace().equals(idKey.getNamespace())) {
                continue;
            }
            copyEntry(source, target, key);
        }
    }

    private static void copyEntry(PersistentDataContainer source, PersistentDataContainer target, NamespacedKey key) {
        if (source.has(key, PersistentDataType.STRING)) {
            target.set(key, PersistentDataType.STRING, source.get(key, PersistentDataType.STRING));
        } else if (source.has(key, PersistentDataType.INTEGER)) {
            target.set(key, PersistentDataType.INTEGER, source.get(key, PersistentDataType.INTEGER));
        } else if (source.has(key, PersistentDataType.LONG)) {
            target.set(key, PersistentDataType.LONG, source.get(key, PersistentDataType.LONG));
        } else if (source.has(key, PersistentDataType.DOUBLE)) {
            target.set(key, PersistentDataType.DOUBLE, source.get(key, PersistentDataType.DOUBLE));
        } else if (source.has(key, PersistentDataType.BYTE)) {
            target.set(key, PersistentDataType.BYTE, source.get(key, PersistentDataType.BYTE));
        }
    }

    public NamespacedKey idKey() {
        return idKey;
    }
}
