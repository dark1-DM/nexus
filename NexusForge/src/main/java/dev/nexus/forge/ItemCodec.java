package dev.nexus.forge;

import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.EquipmentSlotGroup;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import com.google.common.collect.Multimap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/** Reads the forge state of an item and writes it back together with its lore lines and attribute modifiers. */
public final class ItemCodec {

    private final Plugin plugin;
    private final Supplier<ForgeSettings> settings;
    private final Supplier<dev.nexus.core.config.ConfigFile> config;
    private final java.util.function.Function<ItemStack, String> itemId;
    private final NamespacedKey levelKey;
    private final NamespacedKey qualityKey;
    private final NamespacedKey gemsKey;
    private final NamespacedKey modsKey;
    private final NamespacedKey revKey;
    private final NamespacedKey loreKey;

    public ItemCodec(Plugin plugin, Supplier<ForgeSettings> settings, Supplier<dev.nexus.core.config.ConfigFile> config,
                     java.util.function.Function<ItemStack, String> itemId) {
        this.plugin = plugin;
        this.settings = settings;
        this.config = config;
        this.itemId = itemId;
        this.levelKey = new NamespacedKey(plugin, "level");
        this.qualityKey = new NamespacedKey(plugin, "quality");
        this.gemsKey = new NamespacedKey(plugin, "gems");
        this.modsKey = new NamespacedKey(plugin, "mods");
        this.revKey = new NamespacedKey(plugin, "rev");
        this.loreKey = new NamespacedKey(plugin, "lore_lines");
    }

    public ForgeState read(ItemStack stack) {
        if (stack == null || stack.getType().isAir() || !stack.hasItemMeta()) {
            return ForgeState.EMPTY;
        }
        PersistentDataContainer pdc = stack.getItemMeta().getPersistentDataContainer();
        String quality = pdc.get(qualityKey, PersistentDataType.STRING);
        Integer level = pdc.get(levelKey, PersistentDataType.INTEGER);
        String gemRaw = pdc.get(gemsKey, PersistentDataType.STRING);
        List<String> gems = new ArrayList<>();
        if (gemRaw != null && !gemRaw.isEmpty()) {
            for (String g : gemRaw.split(",", -1)) {
                gems.add(g.equals("-") ? "" : g);
            }
        }
        List<ForgeState.Mod> mods = new ArrayList<>();
        String modRaw = pdc.get(modsKey, PersistentDataType.STRING);
        if (modRaw != null && !modRaw.isEmpty()) {
            for (String part : modRaw.split(",")) {
                int colon = part.indexOf(':');
                if (colon > 0) {
                    try {
                        mods.add(new ForgeState.Mod(part.substring(0, colon), Double.parseDouble(part.substring(colon + 1))));
                    } catch (NumberFormatException ignored) {
                        // damaged entry
                    }
                }
            }
        }
        String rev = pdc.get(revKey, PersistentDataType.STRING);
        return new ForgeState(level == null ? 0 : Math.max(0, level), quality, List.copyOf(gems), List.copyOf(mods), rev == null ? "" : rev);
    }

    /** Writes the state with a new revision token, then redraws lore and attribute modifiers. */
    public void write(ItemStack stack, ForgeState state) {
        ItemMeta meta = stack.getItemMeta();
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        ForgeSettings s = settings.get();
        int level = Math.max(0, Math.min(s.maxLevel(), state.level()));
        pdc.set(levelKey, PersistentDataType.INTEGER, level);
        if (state.quality() != null) {
            pdc.set(qualityKey, PersistentDataType.STRING, state.quality());
        }
        StringBuilder gems = new StringBuilder();
        for (String g : state.gems()) {
            gems.append(gems.isEmpty() ? "" : ",").append(g.isEmpty() ? "-" : g);
        }
        pdc.set(gemsKey, PersistentDataType.STRING, gems.toString());
        StringBuilder mods = new StringBuilder();
        for (ForgeState.Mod m : state.mods()) {
            mods.append(mods.isEmpty() ? "" : ",").append(m.id()).append(':').append(String.format(Locale.ROOT, "%.4f", m.roll()));
        }
        pdc.set(modsKey, PersistentDataType.STRING, mods.toString());
        pdc.set(revKey, PersistentDataType.STRING, UUID.randomUUID().toString().substring(0, 8));
        ForgeState now = new ForgeState(level, state.quality(), state.gems(), state.mods(), pdc.get(revKey, PersistentDataType.STRING));
        applyAttributes(meta, stack.getType(), now, s);
        drawLore(meta, stack, now, s);
        stack.setItemMeta(meta);
    }

    /** Redraws lore and attributes from the stored state without changing it (after NexusItems rebuilt the stack). */
    public void redraw(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) {
            return;
        }
        ForgeState state = read(stack);
        if (!state.appraised()) {
            return;
        }
        ItemMeta meta = stack.getItemMeta();
        applyAttributes(meta, stack.getType(), state, settings.get());
        drawLore(meta, stack, state, settings.get());
        stack.setItemMeta(meta);
    }

    // ---- attributes ----

    private record Bonus(Attribute attribute, double amount, String key) {
    }

    /** The bonuses the forge gives an item, each attribute scaled down to its cap when the sum would go over. */
    private Map<String, Bonus> bonuses(Material material, ForgeState state, ForgeSettings s) {
        ForgeCategory cat = ForgeCategory.of(material);
        List<Bonus> all = new ArrayList<>();
        double mult = state.quality() == null ? 1.0 : s.quality(state.quality()).multiplier();
        if (cat == ForgeCategory.WEAPON && state.level() > 0) {
            all.add(new Bonus(Attribute.ATTACK_DAMAGE, state.level() * s.weaponPerLevel() * mult, "up"));
        } else if (cat == ForgeCategory.ARMOR && state.level() > 0) {
            all.add(new Bonus(Attribute.ARMOR, state.level() * s.armorPerLevel() * mult, "up"));
        }
        int i = 0;
        for (ForgeState.Mod m : state.mods()) {
            for (ForgeSettings.ModDef d : s.mods()) {
                if (d.id().equals(m.id())) {
                    all.add(new Bonus(d.attribute(), (d.min() + (d.max() - d.min()) * m.roll()) * mult, "mod" + i));
                }
            }
            i++;
        }
        i = 0;
        for (String g : state.gems()) {
            ForgeSettings.GemDef def = g.isEmpty() ? null : s.gems().get(g);
            if (def != null) {
                all.add(new Bonus(def.attribute(), def.amount(), "gem" + i));
            }
            i++;
        }
        Map<Attribute, Double> totals = new LinkedHashMap<>();
        for (Bonus b : all) {
            totals.merge(b.attribute(), b.amount(), Double::sum);
        }
        Map<String, Bonus> out = new LinkedHashMap<>();
        for (Bonus b : all) {
            double cap = s.caps().getOrDefault(b.attribute(), Double.MAX_VALUE);
            double total = totals.get(b.attribute());
            double scale = total > cap && total > 0 ? cap / total : 1.0;
            out.put(b.key(), new Bonus(b.attribute(), b.amount() * scale, b.key()));
        }
        return out;
    }

    /** The summed forge bonus per attribute on an item, after caps. */
    public Map<Attribute, Double> totals(ItemStack stack) {
        Map<Attribute, Double> out = new LinkedHashMap<>();
        ForgeState state = read(stack);
        bonuses(stack.getType(), state, settings.get()).values().forEach(b -> out.merge(b.attribute(), b.amount(), Double::sum));
        return out;
    }

    private void applyAttributes(ItemMeta meta, Material material, ForgeState state, ForgeSettings s) {
        // Remove what the forge wrote before, keep everything else on the item.
        Multimap<Attribute, AttributeModifier> existing = meta.getAttributeModifiers();
        if (existing != null) {
            for (Map.Entry<Attribute, AttributeModifier> e : new ArrayList<>(existing.entries())) {
                if (e.getValue().getKey().getNamespace().equals(plugin.getName().toLowerCase(Locale.ROOT))) {
                    meta.removeAttributeModifier(e.getKey(), e.getValue());
                }
            }
        }
        Map<String, Bonus> bonuses = bonuses(material, state, s);
        if (bonuses.isEmpty()) {
            return;
        }
        if (!meta.hasAttributeModifiers()) {
            // An item with no modifiers of its own shows the vanilla ones; the first custom one would replace them, so copy them in first.
            for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HAND, EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
                try {
                    Multimap<Attribute, AttributeModifier> defaults = material.getDefaultAttributeModifiers(slot);
                    for (Map.Entry<Attribute, AttributeModifier> e : defaults.entries()) {
                        meta.addAttributeModifier(e.getKey(), e.getValue());
                    }
                } catch (RuntimeException e) {
                    plugin.getLogger().fine("Vanilla attribute modifiers are not available here: " + e.getMessage());
                }
            }
        }
        EquipmentSlotGroup group = ForgeCategory.slotOf(material);
        for (Bonus b : bonuses.values()) {
            if (b.amount() == 0) {
                continue;
            }
            meta.addAttributeModifier(b.attribute(), new AttributeModifier(new NamespacedKey(plugin, b.key()), b.amount(),
                    AttributeModifier.Operation.ADD_NUMBER, group));
        }
    }

    // ---- lore ----

    private void drawLore(ItemMeta meta, ItemStack stack, ForgeState state, ForgeSettings s) {
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        List<Component> lore = meta.hasLore() ? new ArrayList<>(meta.lore()) : new ArrayList<>();
        Integer old = pdc.get(loreKey, PersistentDataType.INTEGER);
        for (int i = 0; i < (old == null ? 0 : old) && !lore.isEmpty(); i++) {
            lore.remove(lore.size() - 1);
        }
        List<Component> mine = lines(stack.getType(), state, s, itemId.apply(stack));
        lore.addAll(mine);
        meta.lore(lore);
        pdc.set(loreKey, PersistentDataType.INTEGER, mine.size());
    }

    private List<Component> lines(Material material, ForgeState state, ForgeSettings s, String customId) {
        dev.nexus.core.config.ConfigFile cfg = config.get();
        List<Component> out = new ArrayList<>();
        out.add(Component.empty());
        ForgeSettings.Quality q = state.quality() == null ? null : s.quality(state.quality());
        if (q != null) {
            out.add(line(cfg.getString("display.quality", "<dark_gray>Quality: <quality_color><quality>"),
                    Placeholders.create().parsed("quality_color", q.color()).parsed("quality", q.name())));
        }
        if (state.level() > 0) {
            out.add(line(cfg.getString("display.level", "<#FFB84D>Upgrade +<level>"), Placeholders.of("level", state.level())));
        }
        for (Map.Entry<String, Bonus> e : bonuses(material, state, s).entrySet()) {
            out.add(line(cfg.getString("display.bonus", "<#5CE1A0>+<amount> <attribute>"),
                    Placeholders.create().add("amount", fmt(e.getValue().amount())).add("attribute", pretty(e.getValue().attribute()))));
        }
        if (state.sockets() > 0) {
            StringBuilder sockets = new StringBuilder();
            for (String g : state.gems()) {
                ForgeSettings.GemDef def = g.isEmpty() ? null : s.gems().get(g);
                sockets.append(def == null ? cfg.getString("display.socket-empty", "<dark_gray>◇") : def.color() + cfg.getString("display.socket-full", "◆")).append(' ');
            }
            out.add(line(cfg.getString("display.sockets", "<gray>Sockets: <sockets>"), Placeholders.create().parsed("sockets", sockets.toString().trim())));
        }
        if (customId != null) {
            for (ForgeSettings.SetDef set : s.sets().values()) {
                if (set.items().contains(customId.toLowerCase(Locale.ROOT))) {
                    out.add(line(cfg.getString("display.set", "<#9d8cff>Set: <set> <dark_gray>(<pieces> pieces)"),
                            Placeholders.create().parsed("set", set.name()).add("pieces", set.items().size())));
                    for (ForgeSettings.SetBonus b : set.bonuses()) {
                        out.add(line(cfg.getString("display.set-bonus", "<dark_gray>  (<pieces>) <gray><text>"),
                                Placeholders.create().add("pieces", b.pieces()).parsed("text", b.text().isEmpty() ? "+" + fmt(b.amount()) + " " + pretty(b.attribute()) : b.text())));
                    }
                }
            }
        }
        return out;
    }

    private static Component line(String template, Placeholders ph) {
        return TextFormatter.parseItem(template, ph.toResolvers());
    }

    public static String fmt(double v) {
        return Math.abs(v - Math.rint(v)) < 1e-9 ? String.valueOf((long) Math.rint(v)) : String.format(Locale.ROOT, "%.2f", v);
    }

    public static String pretty(Attribute a) {
        String key = a.getKey().getKey().replace("generic.", "").replace("player.", "").replace('_', ' ');
        return key.isEmpty() ? key : Character.toUpperCase(key.charAt(0)) + key.substring(1);
    }
}
