package dev.nexus.enchants;

import dev.nexus.core.config.ConfigFile;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Reads and writes custom enchantments on items. The list lives in the item's persistent data as
 * {@code id=level,id=level}; the lore lines are drawn from it, so the lore is never the source of truth.
 * Other plugins reach this through the service registered with the ServicesManager.
 */
public final class EnchantService {

    public enum Result { OK, UNKNOWN, NO_ITEM, WRONG_ITEM, CONFLICT, LIMIT, NOT_BETTER, BAD_LEVEL }

    /** A combination the anvil would offer. */
    public record AnvilPlan(ItemStack result, int cost) {
    }

    public record BookInfo(EnchantDef def, int level) {
    }

    private final Plugin plugin;
    private final NamespacedKey listKey;
    private final NamespacedKey loreKey;
    private final NamespacedKey bookKey;
    private volatile EnchantCatalog catalog;
    private volatile ConfigFile config;

    public EnchantService(Plugin plugin, EnchantCatalog catalog, ConfigFile config) {
        this.plugin = plugin;
        this.catalog = catalog;
        this.config = config;
        this.listKey = new NamespacedKey(plugin, "list");
        this.loreKey = new NamespacedKey(plugin, "lore_lines");
        this.bookKey = new NamespacedKey(plugin, "book");
    }

    public void update(EnchantCatalog catalog, ConfigFile config) {
        this.catalog = catalog;
        this.config = config;
    }

    public EnchantCatalog catalog() {
        return catalog;
    }

    public int perItemLimit() {
        return Math.max(1, config.getInt("limits.per-item", 4));
    }

    // ---- reading ----

    /** The enchantments on the stack, in the order they were added. One persistent data read. */
    public Map<String, Integer> enchantsOf(ItemStack stack) {
        if (stack == null || stack.getType().isAir() || !stack.hasItemMeta()) {
            return Map.of();
        }
        return parse(stack.getItemMeta().getPersistentDataContainer().get(listKey, PersistentDataType.STRING));
    }

    public int levelOf(ItemStack stack, String id) {
        return enchantsOf(stack).getOrDefault(id.toLowerCase(Locale.ROOT), 0);
    }

    private Map<String, Integer> parse(String raw) {
        if (raw == null || raw.isEmpty()) {
            return Map.of();
        }
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String part : raw.split(",")) {
            int eq = part.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            EnchantDef def = catalog.get(part.substring(0, eq));
            if (def == null) {
                continue; // removed from enchants.yml: it simply stops working
            }
            try {
                int level = Integer.parseInt(part.substring(eq + 1));
                if (level >= 1) {
                    out.put(def.id(), Math.min(level, def.maxLevel()));
                }
            } catch (NumberFormatException ignored) {
                // damaged entry, skipped
            }
        }
        return out;
    }

    private static String write(Map<String, Integer> map) {
        StringBuilder sb = new StringBuilder();
        map.forEach((k, v) -> sb.append(sb.isEmpty() ? "" : ",").append(k).append('=').append(v));
        return sb.toString();
    }

    // ---- changing ----

    /**
     * Adds an enchantment or raises its level. Never goes over the definition's maximum level. {@code force} skips the
     * item-type, conflict and per-item limit rules (for admins).
     */
    public Result apply(ItemStack stack, String id, int level, boolean force) {
        EnchantDef def = catalog.get(id);
        if (def == null) {
            return Result.UNKNOWN;
        }
        if (stack == null || stack.getType().isAir() || stack.getAmount() != 1) {
            return Result.NO_ITEM;
        }
        if (level < 1 || level > def.maxLevel()) {
            return Result.BAD_LEVEL;
        }
        Map<String, Integer> current = new LinkedHashMap<>(enchantsOf(stack));
        if (!force) {
            if (!def.fits(stack.getType())) {
                return Result.WRONG_ITEM;
            }
            if (conflicts(def, current)) {
                return Result.CONFLICT;
            }
            if (!current.containsKey(def.id()) && current.size() >= perItemLimit()) {
                return Result.LIMIT;
            }
        }
        if (current.getOrDefault(def.id(), 0) >= level) {
            return Result.NOT_BETTER;
        }
        current.put(def.id(), level);
        store(stack, current);
        return Result.OK;
    }

    public boolean conflicts(EnchantDef def, Map<String, Integer> current) {
        for (String have : current.keySet()) {
            if (have.equals(def.id())) {
                continue;
            }
            EnchantDef other = catalog.get(have);
            if (def.conflicts().contains(have) || (other != null && other.conflicts().contains(def.id()))) {
                return true;
            }
        }
        return false;
    }

    public boolean remove(ItemStack stack, String id) {
        Map<String, Integer> current = new LinkedHashMap<>(enchantsOf(stack));
        if (current.remove(id.toLowerCase(Locale.ROOT)) == null) {
            return false;
        }
        store(stack, current);
        return true;
    }

    /** Removes every custom enchantment (grindstone). */
    public boolean clear(ItemStack stack) {
        if (enchantsOf(stack).isEmpty()) {
            return false;
        }
        store(stack, Map.of());
        return true;
    }

    private void store(ItemStack stack, Map<String, Integer> map) {
        ItemMeta meta = stack.getItemMeta();
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        if (map.isEmpty()) {
            pdc.remove(listKey);
        } else {
            pdc.set(listKey, PersistentDataType.STRING, write(map));
        }
        redrawLore(meta, map);
        stack.setItemMeta(meta);
    }

    /** Draws the enchantment lines at the top of the lore; the lines it added earlier are replaced. */
    private void redrawLore(ItemMeta meta, Map<String, Integer> map) {
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        List<Component> lore = meta.hasLore() ? new ArrayList<>(meta.lore()) : new ArrayList<>();
        Integer old = pdc.get(loreKey, PersistentDataType.INTEGER);
        for (int i = 0; i < (old == null ? 0 : old) && !lore.isEmpty(); i++) {
            lore.remove(0);
        }
        List<Component> mine = new ArrayList<>();
        for (Map.Entry<String, Integer> e : map.entrySet()) {
            EnchantDef def = catalog.get(e.getKey());
            if (def != null) {
                mine.add(line(def, e.getValue()));
            }
        }
        lore.addAll(0, mine);
        meta.lore(lore.isEmpty() ? null : lore);
        if (mine.isEmpty()) {
            pdc.remove(loreKey);
        } else {
            pdc.set(loreKey, PersistentDataType.INTEGER, mine.size());
            meta.setEnchantmentGlintOverride(true);
        }
    }

    /** Redraws the lore of a stack from its stored list, e.g. after a definition changed or NexusItems rebuilt the stack. */
    public void redraw(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) {
            return;
        }
        ItemMeta meta = stack.getItemMeta();
        redrawLore(meta, parse(meta.getPersistentDataContainer().get(listKey, PersistentDataType.STRING)));
        stack.setItemMeta(meta);
    }

    public Component line(EnchantDef def, int level) {
        String color = config.getString("rarities." + def.rarity() + ".color", "<gray>");
        String fmt = config.getString("display.line", "<rarity_color><name> <level>");
        return TextFormatter.parseItem(fmt, Placeholders.create().parsed("rarity_color", color).parsed("name", def.name())
                .add("level", roman(level)).toResolvers());
    }

    public static String roman(int n) {
        String[] r = {"", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};
        return n >= 1 && n < r.length ? r[n] : String.valueOf(n);
    }

    // ---- books ----

    /** An enchanted book holding one enchantment at one level. */
    public ItemStack book(EnchantDef def, int level) {
        int lv = Math.max(1, Math.min(def.maxLevel(), level));
        String color = config.getString("rarities." + def.rarity() + ".color", "<gray>");
        Placeholders ph = Placeholders.create().parsed("rarity_color", color).parsed("name", def.name()).add("level", roman(lv))
                .parsed("description", def.description());
        List<String> lore = new ArrayList<>(config.getStringList("book.lore"));
        ItemStack stack = ItemBuilder.of(Material.ENCHANTED_BOOK).name(config.getString("book.name", "<rarity_color><name> <level> <gray>Book"), ph)
                .lore(lore, ph).glow(true).build();
        ItemMeta meta = stack.getItemMeta();
        meta.getPersistentDataContainer().set(bookKey, PersistentDataType.STRING, def.id() + ":" + lv);
        stack.setItemMeta(meta);
        return stack;
    }

    public Optional<BookInfo> bookInfo(ItemStack stack) {
        if (stack == null || stack.getType() != Material.ENCHANTED_BOOK || !stack.hasItemMeta()) {
            return Optional.empty();
        }
        String raw = stack.getItemMeta().getPersistentDataContainer().get(bookKey, PersistentDataType.STRING);
        if (raw == null) {
            return Optional.empty();
        }
        int colon = raw.indexOf(':');
        EnchantDef def = colon > 0 ? catalog.get(raw.substring(0, colon)) : null;
        if (def == null) {
            return Optional.empty();
        }
        try {
            int level = Integer.parseInt(raw.substring(colon + 1));
            return level >= 1 && level <= def.maxLevel() ? Optional.of(new BookInfo(def, level)) : Optional.empty();
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    // ---- anvil ----

    /** What the anvil offers for {@code first} + {@code second}, or null when the pair does nothing. */
    public AnvilPlan anvil(ItemStack first, ItemStack second) {
        if (first == null || second == null || first.getAmount() != 1) {
            return null;
        }
        Optional<BookInfo> book = bookInfo(second);
        if (book.isEmpty() || second.getAmount() != 1) {
            return null;
        }
        BookInfo b = book.get();
        Optional<BookInfo> firstBook = bookInfo(first);
        if (firstBook.isPresent()) {
            BookInfo f = firstBook.get();
            if (!f.def().id().equals(b.def().id())) {
                return null; // one book holds one enchantment
            }
            int next = f.level() == b.level() ? f.level() + 1 : Math.max(f.level(), b.level());
            next = Math.min(next, f.def().maxLevel());
            if (next <= f.level()) {
                return null;
            }
            return new AnvilPlan(book(f.def(), next), cost(next));
        }
        EnchantDef def = b.def();
        if (!def.fits(first.getType())) {
            return null;
        }
        Map<String, Integer> current = enchantsOf(first);
        if (conflicts(def, current)) {
            return null;
        }
        int have = current.getOrDefault(def.id(), 0);
        if (have == 0 && current.size() >= perItemLimit()) {
            return null;
        }
        int next = have == b.level() ? have + 1 : Math.max(have, b.level());
        next = Math.min(next, def.maxLevel());
        if (next <= have) {
            return null;
        }
        ItemStack result = first.clone();
        if (apply(result, def.id(), next, false) != Result.OK) {
            return null;
        }
        return new AnvilPlan(result, cost(next));
    }

    private int cost(int level) {
        return Math.max(1, config.getInt("anvil.base-cost", 2) + config.getInt("anvil.cost-per-level", 3) * level);
    }
}
