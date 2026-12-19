package dev.nexus.menus.studio;

import dev.nexus.core.item.ItemParser;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * What a server owner changed on top of a plugin's own menu definition: a title, a row count and per-slot buttons.
 * Instances are immutable; every {@code with...} method returns a new, validated copy, which is what the editor's
 * undo history relies on.
 * <p>
 * On disk (plugins/NexusMenus/customizations/&lt;Plugin&gt;/&lt;menu&gt;.yml):
 * <pre>
 * schema: 1
 * title: "&lt;gold&gt;Warps"
 * rows: 4
 * slots:
 *   13: { material: DIAMOND, name: "&lt;aqua&gt;Spawn", action: "command:spawn" }
 *   20: { remove: true }
 * </pre>
 * The plugin's own file is never touched, so plugin updates and customisations do not interfere.
 */
public final class MenuCustomization {

    /** Current file format. Older files are upgraded in {@link #migrate}; newer ones are refused. */
    public static final int SCHEMA = 1;

    public static final int MAX_TEXT = 256;
    public static final int MAX_LORE_LINES = 24;
    public static final int MAX_ACTION = 256;

    /** Item keys a customised slot may carry. Everything else is rejected so a typo never silently does nothing. */
    private static final Set<String> ITEM_KEYS = Set.of("material", "amount", "name", "lore", "glow", "custom-model-data",
            "item-model", "tooltip-style", "hide-tooltip", "hide-attributes", "skull-texture", "skull-owner", "action",
            "permission", "sound", "visible-if");

    private static final java.util.regex.Pattern PLUGIN_ACTION = java.util.regex.Pattern.compile("[A-Za-z0-9_\\-]{1,64}");
    private static final java.util.regex.Pattern NAMESPACED = java.util.regex.Pattern.compile("[a-z0-9_.\\-]+:[a-z0-9_.\\-/]+");
    private static final java.util.regex.Pattern SOUND = java.util.regex.Pattern.compile("[A-Za-z0-9_.:\\-]{1,64}");
    public static final int MAX_CONDITIONS = 5;
    private static final java.util.regex.Pattern PERMISSION = java.util.regex.Pattern.compile("[A-Za-z0-9_.\\-*]{1,128}");

    public static final MenuCustomization EMPTY = new MenuCustomization(null, null, new TreeMap<>());

    /** One customised slot: either removed, or a complete button definition. */
    public record SlotEdit(boolean removed, Map<String, Object> item) {
        public SlotEdit {
            item = removed ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(item));
        }

        public static SlotEdit remove() {
            return new SlotEdit(true, Map.of());
        }

        public static SlotEdit button(Map<String, Object> item) {
            return new SlotEdit(false, item);
        }
    }

    /** Thrown for a customisation that does not pass validation; the message names the offending field. */
    public static final class Invalid extends IllegalArgumentException {
        public Invalid(String message) {
            super(message);
        }
    }

    /** The outcome of laying a customisation over a menu: the new layout and items plus what could not be applied. */
    public record Applied(List<String> layout, ConfigurationSection items, List<String> skipped) {
    }

    private final String title;
    private final Integer rows;
    private final TreeMap<Integer, SlotEdit> slots;

    private MenuCustomization(String title, Integer rows, TreeMap<Integer, SlotEdit> slots) {
        this.title = title;
        this.rows = rows;
        this.slots = slots;
    }

    // ---------------------------------------------------------------- reading

    public String title() {
        return title;
    }

    public Integer rows() {
        return rows;
    }

    public Map<Integer, SlotEdit> slots() {
        return Collections.unmodifiableMap(slots);
    }

    public SlotEdit slot(int slot) {
        return slots.get(slot);
    }

    public boolean isEmpty() {
        return title == null && rows == null && slots.isEmpty();
    }

    // ---------------------------------------------------------------- editing

    public MenuCustomization withTitle(String newTitle) {
        if (newTitle != null) {
            checkText("title", newTitle);
        }
        return new MenuCustomization(newTitle, rows, slots);
    }

    public MenuCustomization withRows(Integer newRows) {
        if (newRows != null && (newRows < 1 || newRows > 6)) {
            throw new Invalid("rows must be between 1 and 6");
        }
        return new MenuCustomization(title, newRows, slots);
    }

    public MenuCustomization withSlot(int slot, SlotEdit edit) {
        checkSlot(slot);
        TreeMap<Integer, SlotEdit> copy = new TreeMap<>(slots);
        if (edit == null) {
            copy.remove(slot);
        } else {
            if (!edit.removed()) {
                validateItem("slots." + slot, edit.item());
            }
            copy.put(slot, edit);
        }
        return new MenuCustomization(title, rows, copy);
    }

    // ---------------------------------------------------------------- validation

    private static void checkSlot(int slot) {
        if (slot < 0 || slot > 53) {
            throw new Invalid("slot " + slot + " is outside 0-53");
        }
    }

    private static void checkText(String field, String value) {
        if (value.length() > MAX_TEXT) {
            throw new Invalid(field + " is longer than " + MAX_TEXT + " characters");
        }
        if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0) {
            throw new Invalid(field + " must be a single line");
        }
    }

    /** Checks an item definition; the message names the field that failed. */
    public static void validateItem(String where, Map<String, Object> item) {
        for (Map.Entry<String, Object> e : item.entrySet()) {
            String key = e.getKey();
            Object v = e.getValue();
            String field = where + "." + key;
            if (!ITEM_KEYS.contains(key)) {
                throw new Invalid(field + " is not a supported item option");
            }
            switch (key) {
                case "material" -> {
                    if (!(v instanceof String s) || ItemParser.parseMaterial(s) == null) {
                        throw new Invalid(field + " is not an item material: " + v);
                    }
                }
                case "amount" -> {
                    if (!(v instanceof Integer n) || n < 1 || n > 99) {
                        throw new Invalid(field + " must be a whole number from 1 to 99");
                    }
                }
                case "name" -> {
                    if (!(v instanceof String s)) {
                        throw new Invalid(field + " must be text");
                    }
                    checkText(field, s);
                }
                case "lore" -> {
                    if (!(v instanceof List<?> list) || list.size() > MAX_LORE_LINES) {
                        throw new Invalid(field + " must be a list of at most " + MAX_LORE_LINES + " lines");
                    }
                    for (Object line : list) {
                        if (!(line instanceof String s)) {
                            throw new Invalid(field + " may only contain text lines");
                        }
                        checkText(field, s);
                    }
                }
                case "glow", "hide-tooltip", "hide-attributes" -> {
                    if (!(v instanceof Boolean)) {
                        throw new Invalid(field + " must be true or false");
                    }
                }
                case "custom-model-data" -> {
                    if (!(v instanceof Integer n) || n < 0) {
                        throw new Invalid(field + " must be a whole number, 0 or more");
                    }
                }
                case "item-model", "tooltip-style" -> {
                    if (!(v instanceof String s) || !NAMESPACED.matcher(s).matches()) {
                        throw new Invalid(field + " must look like namespace:key");
                    }
                }
                case "skull-texture", "skull-owner" -> {
                    if (!(v instanceof String s) || s.isBlank() || s.length() > 2048) {
                        throw new Invalid(field + " must be non-empty text");
                    }
                }
                case "action" -> validateAction(field, v);
                case "sound" -> {
                    if (!(v instanceof String s) || !SOUND.matcher(s).matches()) {
                        throw new Invalid(field + " is not a sound name");
                    }
                }
                case "visible-if" -> {
                    if (!(v instanceof List<?> list) || list.size() > MAX_CONDITIONS) {
                        throw new Invalid(field + " must be a list of at most " + MAX_CONDITIONS + " conditions");
                    }
                    for (Object rule : list) {
                        try {
                            dev.nexus.menus.MenuCondition.parse(String.valueOf(rule));
                        } catch (IllegalArgumentException bad) {
                            throw new Invalid(field + ": " + bad.getMessage());
                        }
                    }
                }
                case "permission" -> {
                    if (!(v instanceof String s) || !PERMISSION.matcher(s).matches()) {
                        throw new Invalid(field + " is not a valid permission node");
                    }
                }
                default -> throw new Invalid(field + " is not a supported item option");
            }
        }
        if (!item.containsKey("material")) {
            throw new Invalid(where + ".material is required");
        }
    }

    private static void validateAction(String field, Object v) {
        if (!(v instanceof String s) || s.isBlank()) {
            throw new Invalid(field + " must be text");
        }
        if (s.length() > MAX_ACTION || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) {
            throw new Invalid(field + " is too long or spans several lines");
        }
        if (s.regionMatches(true, 0, "command:", 0, 8)) {
            if (s.substring(8).isBlank()) {
                throw new Invalid(field + " has no command after command:");
            }
        } else if (!PLUGIN_ACTION.matcher(s).matches()) {
            throw new Invalid(field + " is not a known action name: " + s);
        }
    }

    // ---------------------------------------------------------------- file format

    /**
     * Reads and validates a customisation file.
     *
     * @throws Invalid when the content is not a usable customisation (message says which field)
     */
    public static MenuCustomization parse(ConfigurationSection yaml) {
        int schema = yaml.getInt("schema", 1);
        if (schema > SCHEMA) {
            throw new Invalid("schema " + schema + " is newer than this NexusMenus understands (" + SCHEMA + ")");
        }
        if (schema < 1) {
            throw new Invalid("schema must be 1 or higher");
        }
        migrate(yaml, schema);
        for (String key : yaml.getKeys(false)) {
            if (!Set.of("schema", "plugin", "menu", "title", "rows", "slots").contains(key)) {
                throw new Invalid(key + " is not a supported key");
            }
        }
        MenuCustomization result = EMPTY;
        if (yaml.contains("title")) {
            if (!yaml.isString("title")) {
                throw new Invalid("title must be text");
            }
            result = result.withTitle(yaml.getString("title"));
        }
        if (yaml.contains("rows")) {
            if (!yaml.isInt("rows")) {
                throw new Invalid("rows must be a whole number");
            }
            result = result.withRows(yaml.getInt("rows"));
        }
        ConfigurationSection slotSection = yaml.getConfigurationSection("slots");
        if (yaml.contains("slots") && slotSection == null) {
            throw new Invalid("slots must be a map of slot numbers");
        }
        if (slotSection != null) {
            for (String key : slotSection.getKeys(false)) {
                int slot;
                try {
                    slot = Integer.parseInt(key);
                } catch (NumberFormatException e) {
                    throw new Invalid("slots." + key + " is not a slot number");
                }
                ConfigurationSection s = slotSection.getConfigurationSection(key);
                if (s == null) {
                    throw new Invalid("slots." + key + " must be a map");
                }
                if (s.getBoolean("remove", false)) {
                    result = result.withSlot(slot, SlotEdit.remove());
                } else {
                    Map<String, Object> item = new LinkedHashMap<>();
                    for (String field : s.getKeys(false)) {
                        item.put(field, s.get(field));
                    }
                    result = result.withSlot(slot, SlotEdit.button(item));
                }
            }
        }
        return result;
    }

    /** Upgrades an older file in place. No format change has happened yet; this is where the steps will go. */
    private static void migrate(ConfigurationSection yaml, int from) {
        // schema 1 is current
    }

    public YamlConfiguration toYaml(String menuPath) {
        return toYaml(null, menuPath);
    }

    /** As {@link #toYaml(String)}, with the owning plugin named too (export files carry it so they can be imported). */
    public YamlConfiguration toYaml(String plugin, String menuPath) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("schema", SCHEMA);
        if (plugin != null) {
            yaml.set("plugin", plugin);
        }
        yaml.set("menu", menuPath);
        if (title != null) {
            yaml.set("title", title);
        }
        if (rows != null) {
            yaml.set("rows", rows);
        }
        for (Map.Entry<Integer, SlotEdit> e : slots.entrySet()) {
            String base = "slots." + e.getKey();
            if (e.getValue().removed()) {
                yaml.set(base + ".remove", true);
            } else {
                e.getValue().item().forEach((k, v) -> yaml.set(base + "." + k, v));
            }
        }
        return yaml;
    }

    // ---------------------------------------------------------------- applying

    /**
     * Lays this customisation over a menu definition.
     *
     * @param layout the menu's rows (9 characters each)
     * @param items  the menu's item definitions, keyed by layout character or name; not modified
     */
    public Applied apply(List<String> layout, ConfigurationSection items) {
        List<String> rowsOut = new ArrayList<>(layout);
        List<String> skipped = new ArrayList<>();
        if (rows != null && rows != rowsOut.size()) {
            if (rows < rowsOut.size() && containsContent(rowsOut.subList(rows, rowsOut.size()), items)) {
                skipped.add("rows: " + rows + " would cut off slots the plugin fills itself");
            } else {
                while (rowsOut.size() > rows) {
                    rowsOut.remove(rowsOut.size() - 1);
                }
                while (rowsOut.size() < rows) {
                    rowsOut.add(" ".repeat(9));
                }
            }
        }
        MemoryConfiguration merged = new MemoryConfiguration();
        if (items != null) {
            for (String key : items.getKeys(false)) {
                merged.set(key, items.get(key));
            }
        }
        for (Map.Entry<Integer, SlotEdit> e : slots.entrySet()) {
            int slot = e.getKey();
            int row = slot / 9;
            if (row >= rowsOut.size()) {
                skipped.add("slot " + slot + " is outside the menu");
                continue;
            }
            char c = rowsOut.get(row).charAt(slot % 9);
            if (c != ' ' && !merged.getKeys(false).contains(String.valueOf(c))) {
                skipped.add("slot " + slot + " is filled by the plugin and cannot be replaced");
                continue;
            }
            StringBuilder sb = new StringBuilder(rowsOut.get(row));
            sb.setCharAt(slot % 9, ' ');
            rowsOut.set(row, sb.toString());
            dropExplicit(merged, slot);
            if (!e.getValue().removed()) {
                MemoryConfiguration def = new MemoryConfiguration();
                e.getValue().item().forEach(def::set);
                def.set("slot", slot);
                merged.set("studio-" + slot, def);
            }
        }
        return new Applied(Collections.unmodifiableList(rowsOut), merged, List.copyOf(skipped));
    }

    private static boolean containsContent(List<String> cut, ConfigurationSection items) {
        for (String row : cut) {
            for (char c : row.toCharArray()) {
                if (c != ' ' && (items == null || !items.getKeys(false).contains(String.valueOf(c)))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Removes items that name {@code slot} through {@code slot:} or {@code slots:} so they cannot reappear there. */
    private static void dropExplicit(MemoryConfiguration items, int slot) {
        for (String key : new ArrayList<>(items.getKeys(false))) {
            ConfigurationSection def = items.getConfigurationSection(key);
            if (def == null) {
                continue;
            }
            if (def.isInt("slot") && def.getInt("slot") == slot) {
                items.set(key, null);
                continue;
            }
            List<?> list = def.getList("slots");
            if (list != null && list.contains(slot)) {
                MemoryConfiguration copy = new MemoryConfiguration();
                for (String k : def.getKeys(false)) {
                    copy.set(k, def.get(k));
                }
                List<Object> rest = new ArrayList<>(list);
                rest.removeIf(o -> Objects.equals(o, slot));
                if (rest.isEmpty() && !def.contains("slot")) {
                    items.set(key, null);
                } else {
                    copy.set("slots", rest);
                    items.set(key, copy);
                }
            }
        }
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof MenuCustomization other && Objects.equals(title, other.title)
                && Objects.equals(rows, other.rows) && slots.equals(other.slots);
    }

    @Override
    public int hashCode() {
        return Objects.hash(title, rows, slots);
    }
}
