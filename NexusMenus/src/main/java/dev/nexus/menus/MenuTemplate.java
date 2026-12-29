package dev.nexus.menus;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.menus.studio.MenuCustomization;
import dev.nexus.menus.studio.Studio;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * A menu defined in YAML. Every Nexus GUI is configured this way:
 * <pre>
 * title: "&lt;gradient:#7F5AF0:#4F8CFF&gt;Your Homes&lt;/gradient&gt;"
 * permission: ""                 # optional permission to open the menu
 * open-sound: menu-open          # optional; NexusCore sound name or raw sound, "" for none
 * layout:                        # 1-6 rows of 9 characters
 *   - "#########"
 *   - "#.......#"
 *   - "#########"
 *   - "B##&lt;C&gt;###"
 * items:
 *   '#': { preset: filler }      # single characters fill every matching layout slot
 *   'B': { preset: back }
 *   '&lt;': { preset: previous-page }
 *   '&gt;': { preset: next-page }
 *   'C': { preset: close }
 *   create:                      # longer names are placed by slot number instead
 *     slot: 49
 *     material: LIME_DYE
 *     name: "&lt;green&gt;New home"
 *     action: create-home
 * </pre>
 * Layout characters without an item (like {@code .}) are left empty; plugins fill them with content.
 * Built-in actions: {@code close}, {@code back}, {@code previous-page}, {@code next-page}, {@code refresh} and
 * {@code command:<command>} (run as the player). Plugins add their own action names.
 * Buttons whose action has nowhere to go (back with no parent menu, page buttons on the first/last page) are
 * hidden, or replaced by their {@code unavailable} item, unless {@code show-when-unavailable: true}.
 * Pages are available as {@code <page>} and {@code <pages>} in item text.
 * An item with {@code permission: some.node} is only shown and clickable for viewers with that permission; others
 * see its {@code locked} item instead (for example {@code locked: { preset: filler }}), or nothing.
 * <p>
 * Texts ({@code title}, item {@code name} and {@code lore}, and plugin texts read with {@link #text}/{@link #lines})
 * are translatable: for a menu at {@code homes} in menus.yml, the item 'I' name is looked up as
 * {@code menus.homes.items.I.name} in the plugin's messages.yml and its {@code lang/messages_<code>.yml} files.
 * Order: the viewer's language file, then the value in menus.yml (servers that still have their own texts there keep
 * them), then messages.yml. Preset buttons (back, close, ...) are translated with {@code presets.<preset>.name} and
 * {@code .lore} in NexusMenus' language files.
 */
public final class MenuTemplate {

    private final String title;
    /** Set when the server owner customised the title in GUI Studio; it wins over every translation. */
    private final boolean customTitle;
    private final List<String> layout;
    private final ConfigurationSection items;
    private final List<String> skipped;
    private final ConfigurationSection root;
    private final String textBase;
    private Menu boundMenu;
    private Placeholders titlePlaceholders;
    private java.util.function.Function<Player, Placeholders> titleSource;

    private MenuTemplate(ConfigurationSection root, MenuCustomization custom) {
        this.root = root;
        ConfigurationSection preset = layoutPreset(root);
        List<String> rows = new ArrayList<>();
        List<String> layoutRows = root.isList("layout") || preset == null ? root.getStringList("layout")
                : preset.getStringList("layout");
        for (String row : layoutRows) {
            StringBuilder sb = new StringBuilder(row);
            if (sb.length() > 9) {
                sb.setLength(9);
            }
            while (sb.length() < 9) {
                sb.append(' ');
            }
            rows.add(sb.toString());
            if (rows.size() == 6) {
                break;
            }
        }
        if (rows.isEmpty()) {
            int count = Math.max(1, Math.min(6, root.getInt("rows", 3)));
            for (int i = 0; i < count; i++) {
                rows.add("         ");
            }
        }
        ConfigurationSection mergedItems = mergeItems(preset == null ? null : preset.getConfigurationSection("items"),
                root.getConfigurationSection("items"));
        String menuTitle = root.getString("title", "Menu");
        boolean titleSet = false;
        List<String> notes = List.of();
        if (custom != null && !custom.isEmpty()) {
            MenuCustomization.Applied applied = custom.apply(rows, mergedItems);
            rows = new ArrayList<>(applied.layout());
            mergedItems = applied.items();
            notes = applied.skipped();
            if (custom.title() != null) {
                menuTitle = custom.title();
                titleSet = true;
            }
        }
        this.title = menuTitle;
        this.customTitle = titleSet;
        this.skipped = notes;
        this.layout = Collections.unmodifiableList(rows);
        this.items = mergedItems;
        this.textBase = "menus." + root.getCurrentPath();
    }

    /**
     * {@code layout-preset: <name>} takes the layout and items of {@code layout-presets.<name>} from NexusMenus'
     * menus.yml (Stage 5); the menu's own {@code layout} and {@code items} still win.
     */
    private static ConfigurationSection layoutPreset(ConfigurationSection root) {
        String name = root.getString("layout-preset");
        return name == null || name.isBlank() ? null : GuiContext.layoutPreset(name);
    }

    private static ConfigurationSection mergeItems(ConfigurationSection base, ConfigurationSection own) {
        if (base == null) {
            return own;
        }
        org.bukkit.configuration.MemoryConfiguration merged = new org.bukkit.configuration.MemoryConfiguration();
        for (String key : base.getKeys(false)) {
            merged.set(key, base.get(key));
        }
        if (own != null) {
            for (String key : own.getKeys(false)) {
                merged.set(key, own.get(key));
            }
        }
        return merged;
    }

    public static MenuTemplate from(ConfigurationSection section) {
        if (section == null) {
            throw new IllegalArgumentException("Menu configuration section is missing");
        }
        MenuTemplate template = new MenuTemplate(section, Studio.stored(section));
        if (!template.skipped.isEmpty()) {
            Studio.warn(section, template.skipped);
        }
        return template;
    }

    /** The menu as it would look with {@code customization} applied instead of the stored one (GUI Studio previews). */
    public static MenuTemplate preview(ConfigurationSection section, MenuCustomization customization) {
        return new MenuTemplate(section, customization);
    }

    /** What could not be applied from the server owner's customisation (empty normally). */
    public List<String> skippedCustomizations() {
        return skipped;
    }

    /** Layout positions the plugin fills itself: a layout character that has no item definition. */
    public List<Integer> contentSlots() {
        List<Integer> out = new ArrayList<>();
        for (int r = 0; r < layout.size(); r++) {
            for (int c = 0; c < 9; c++) {
                char ch = layout.get(r).charAt(c);
                if (ch != ' ' && (items == null || !items.getKeys(false).contains(String.valueOf(ch)))) {
                    out.add(r * 9 + c);
                }
            }
        }
        return out;
    }

    /** The button definition at every slot that holds a static item (before presets are resolved). */
    public Map<Integer, ConfigurationSection> staticItems() {
        Map<Integer, ConfigurationSection> out = new java.util.TreeMap<>();
        if (items == null) {
            return out;
        }
        for (String key : items.getKeys(false)) {
            ConfigurationSection def = localized(items.getConfigurationSection(key), "items." + key);
            if (def == null) {
                continue;
            }
            List<Integer> targets = new ArrayList<>();
            if (key.length() == 1) {
                targets.addAll(slots(key.charAt(0)));
            }
            if (def.isInt("slot")) {
                targets.add(def.getInt("slot"));
            }
            for (Object o : def.getList("slots", List.of())) {
                if (o instanceof Number n) {
                    targets.add(n.intValue());
                }
            }
            for (int slot : targets) {
                out.put(slot, def);
            }
        }
        return out;
    }

    public int rows() {
        return layout.size();
    }

    public Component title(Placeholders placeholders) {
        this.titlePlaceholders = placeholders;
        return titleFor(viewer(), placeholders);
    }

    private Component titleFor(Player viewer, Placeholders placeholders) {
        // An inventory title is fixed when the menu opens, so page numbers cannot live in it: drop the tokens.
        String raw = (customTitle ? title : text("title", title, viewer)).replaceAll("\\s*[(\\[]?<page>\\s*/\\s*<pages>[)\\]]?", "");
        String text = placeholders == null ? raw : placeholders.applyBraces(raw);
        return TextFormatter.parse(text, placeholders == null ? new TagResolver[0] : placeholders.toResolvers());
    }

    /** For titles that name something only known per viewer (a town, a player): called each time the menu opens. */
    public MenuTemplate titleWith(java.util.function.Function<Player, Placeholders> source) {
        this.titleSource = source;
        return this;
    }

    /** Applies the menu-level settings (permission, open sound, per-player title) to a menu. */
    public <M extends Menu> M configure(M menu) {
        bind(menu);
        Placeholders ph = titlePlaceholders;
        menu.titleResolver(player -> titleFor(player, titleSource == null ? ph : titleSource.apply(player)));
        String perm = root.getString("permission", "");
        if (!perm.isBlank()) {
            menu.permission(perm);
        }
        if (root.contains("open-sound")) {
            menu.openSound(root.getString("open-sound", ""));
        }
        return menu;
    }

    /** All slots marked with {@code symbol}, in reading order. */
    public List<Integer> slots(char symbol) {
        List<Integer> out = new ArrayList<>();
        for (int r = 0; r < layout.size(); r++) {
            String row = layout.get(r);
            for (int c = 0; c < 9; c++) {
                if (row.charAt(c) == symbol) {
                    out.add(r * 9 + c);
                }
            }
        }
        return out;
    }

    /** The raw configuration (for plugin-specific keys such as {@code entry-item}). */
    public ConfigurationSection section() {
        return root;
    }

    /** Builds an item from a sub-section of this menu's config, e.g. {@code entry-item}. */
    public ItemStack item(String path, Placeholders placeholders) {
        return ItemParser.parse(localized(root.getConfigurationSection(path), path), placeholders);
    }

    public ItemBuilder itemBuilder(String path, Placeholders placeholders) {
        return ItemParser.builder(localized(root.getConfigurationSection(path), path), placeholders);
    }

    // ------------------------------------------------------------------ translations

    /** Ties this template to the menu it draws, so texts follow the menu viewer's language. */
    public MenuTemplate bind(Menu menu) {
        this.boundMenu = menu;
        return this;
    }

    private Player viewer() {
        return boundMenu == null ? null : boundMenu.viewer();
    }

    private List<dev.nexus.core.message.MessageBundle> bundles() {
        List<dev.nexus.core.message.MessageBundle> out = new ArrayList<>(2);
        dev.nexus.core.api.NexusAPI api = dev.nexus.core.api.Nexus.isAvailable() ? dev.nexus.core.api.Nexus.api() : null;
        if (api == null) {
            return out;
        }
        if (boundMenu != null) {
            dev.nexus.core.message.MessageBundle own = api.messages().find(boundMenu.owner(), "messages.yml");
            if (own != null) {
                out.add(own);
            }
        }
        NexusMenus menus = NexusMenus.get();
        if (menus != null) {
            dev.nexus.core.message.MessageBundle shared = api.messages().find(menus, "messages.yml");
            if (shared != null && !out.contains(shared)) {
                out.add(shared);
            }
        }
        return out;
    }

    /** The text value (String or List) at {@code sub} below this menu, or null. See the class comment for the order. */
    private Object value(String sub, Player viewer) {
        String key = textBase + "." + sub;
        List<dev.nexus.core.message.MessageBundle> bundles = bundles();
        for (dev.nexus.core.message.MessageBundle b : bundles) {
            Object t = b.translatedValue(key, viewer);
            if (t != null) {
                return t;
            }
        }
        if (root.isString(sub) || root.isList(sub)) {
            return root.isList(sub) ? root.getStringList(sub) : root.getString(sub);
        }
        for (dev.nexus.core.message.MessageBundle b : bundles) {
            Object m = b.mainValue(key);
            if (m != null) {
                return m;
            }
        }
        return null;
    }

    /** A translatable single-line text below this menu (e.g. {@code reward-name}), or {@code def}. */
    public String text(String sub, String def) {
        return text(sub, def, viewer());
    }

    private String text(String sub, String def, Player viewer) {
        Object v = value(sub, viewer);
        if (v instanceof String str) {
            return str;
        }
        if (v instanceof List<?> list) {
            return String.join("\n", list.stream().map(String::valueOf).toList());
        }
        return def;
    }

    /** Translatable lines below this menu (e.g. {@code crate-lore}); empty when absent. */
    public List<String> lines(String sub) {
        Object v = value(sub, viewer());
        if (v instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        if (v instanceof String str) {
            return str.isEmpty() ? List.of() : List.of(str);
        }
        return List.of();
    }

    /**
     * The item section at {@code sub} with its name and lore replaced by their translations; the section itself when
     * nothing changes.
     */
    ConfigurationSection localized(ConfigurationSection def, String sub) {
        if (def == null) {
            return null;
        }
        Player viewer = viewer();
        Object name = value(sub + ".name", viewer);
        Object lore = value(sub + ".lore", viewer);
        String preset = def.getString("preset");
        if (preset != null && !def.contains("name")) {
            for (dev.nexus.core.message.MessageBundle b : bundles()) {
                Object pn = b.translatedValue("presets." + preset.toLowerCase(Locale.ROOT) + ".name", viewer);
                Object pl = b.translatedValue("presets." + preset.toLowerCase(Locale.ROOT) + ".lore", viewer);
                if (pn != null || pl != null) {
                    name = name == null ? pn : name;
                    lore = lore == null ? pl : lore;
                    break;
                }
            }
        }
        ConfigurationSection unavailable = def.getConfigurationSection("unavailable");
        ConfigurationSection locked = def.getConfigurationSection("locked");
        ConfigurationSection unavailableL = unavailable == null ? null : localized(unavailable, sub + ".unavailable");
        ConfigurationSection lockedL = locked == null ? null : localized(locked, sub + ".locked");
        boolean sameName = name == null || java.util.Objects.equals(name, def.get("name"));
        boolean sameLore = lore == null || (def.isList("lore") && java.util.Objects.equals(lore, def.getStringList("lore")));
        if (sameName && sameLore && unavailableL == unavailable && lockedL == locked) {
            return def;
        }
        org.bukkit.configuration.MemoryConfiguration copy = new org.bukkit.configuration.MemoryConfiguration();
        for (String key : def.getKeys(false)) {
            copy.set(key, def.get(key));
        }
        if (name != null) {
            copy.set("name", name instanceof List<?> l ? String.join(" ", l.stream().map(String::valueOf).toList()) : name);
        }
        if (lore != null) {
            copy.set("lore", lore instanceof String str ? List.of(str) : lore);
        }
        if (unavailableL != null) {
            copy.set("unavailable", unavailableL);
        }
        if (lockedL != null) {
            copy.set("locked", lockedL);
        }
        return copy;
    }

    /**
     * Places the template's static items in the menu.
     *
     * @param handlers handlers for custom action names (may be empty or null)
     */
    public void apply(Menu menu, Placeholders placeholders, Map<String, Consumer<MenuClick>> handlers) {
        if (boundMenu == null) {
            bind(menu);
        }
        if (items == null) {
            return;
        }
        Placeholders ph = Placeholders.create().addAll(placeholders);
        if (menu instanceof PaginatedMenu paged) {
            if (!ph.has("page")) {
                ph.add("page", paged.page() + 1);
            }
            if (!ph.has("pages")) {
                ph.add("pages", paged.pageCount());
            }
            if (!ph.has("search")) {
                ph.add("search", paged.search() == null ? text("search-none", "-") : paged.search());
            }
        }
        for (String key : items.getKeys(false)) {
            ConfigurationSection def = localized(items.getConfigurationSection(key), "items." + key);
            if (def == null) {
                continue;
            }
            List<Integer> targets = new ArrayList<>();
            if (key.length() == 1) {
                targets.addAll(slots(key.charAt(0)));
            }
            if (def.isInt("slot")) {
                targets.add(def.getInt("slot"));
            }
            for (Object o : def.getList("slots", List.of())) {
                if (o instanceof Number n) {
                    targets.add(n.intValue());
                }
            }
            if (targets.isEmpty()) {
                continue;
            }
            ConfigurationSection effective = GuiContext.resolve(def);
            String action = effective.getString("action", "").trim();
            String permission = effective.getString("permission", "").trim();
            boolean conditionsPass = !effective.isList("visible-if")
                    || MenuCondition.allPass(effective.getStringList("visible-if"), menu.viewer());
            if (!conditionsPass || (!permission.isEmpty() && !hasPermission(menu.viewer(), permission))) {
                // Button the viewer may not use: show the 'locked' item if there is one, otherwise nothing.
                ItemStack locked = effective.isConfigurationSection("locked")
                        ? ItemParser.parse(effective.getConfigurationSection("locked"), ph) : null;
                if (locked != null) {
                    for (int slot : targets) {
                        menu.set(slot, locked, null);
                    }
                }
                continue;
            }
            // A plugin's own handler for an action name (e.g. its own "search") replaces the built-in rules.
            boolean hasHandler = handlers != null && action != null && handlers.containsKey(action.toLowerCase(Locale.ROOT));
            // 'requires-handler: true' marks a plugin-specific button that exists only while the plugin supplies its action.
            boolean available = hasHandler || (!effective.getBoolean("requires-handler", false) && isAvailable(menu, action));
            ItemStack stack = null;
            Consumer<MenuClick> handler = null;
            if (available || effective.getBoolean("show-when-unavailable", false)) {
                stack = ItemParser.parse(def, ph);
                handler = available && !action.isEmpty() ? resolveAction(menu, action, handlers) : null;
                String sound = effective.getString("sound", "").trim();
                if (handler != null && !sound.isEmpty()) {
                    // A button's own sound replaces the shared click sound for this button.
                    Consumer<MenuClick> plain = handler;
                    handler = MenuItem.clicks(click -> {
                        GuiContext.sounds().play(click.player(), sound);
                        plain.accept(click);
                    }, new MenuItem(null, plain).also().toArray(org.bukkit.event.inventory.ClickType[]::new));
                }
                if (handler != null && !permission.isEmpty()) {
                    // Checked again on click, so a menu opened before a permission was removed can't be used.
                    Consumer<MenuClick> inner = handler;
                    handler = click -> {
                        if (click.player().hasPermission(permission)) {
                            inner.accept(click);
                        }
                    };
                }
            } else if (effective.isConfigurationSection("unavailable")) {
                stack = ItemParser.parse(effective.getConfigurationSection("unavailable"), ph);
            }
            if (stack == null) {
                continue;
            }
            for (int slot : targets) {
                menu.set(slot, stack, handler);
            }
            if (handler != null && action.equalsIgnoreCase("back")) {
                menu.backButtonShown();
            }
        }
    }

    private static boolean hasPermission(org.bukkit.entity.Player viewer, String permission) {
        return viewer != null && viewer.hasPermission(permission);
    }

    private static boolean isAvailable(Menu menu, String action) {
        String a = action.toLowerCase(Locale.ROOT);
        if (a.equals("back")) {
            return menu.hasParent();
        }
        if (a.equals("search")) {
            return menu instanceof PaginatedMenu paged && paged.searchable();
        }
        if (a.equals("clear-search")) {
            return menu instanceof PaginatedMenu paged && paged.searchable() && paged.search() != null;
        }
        if (menu instanceof PaginatedMenu paged) {
            if (a.equals("previous-page")) {
                return paged.hasPrevious();
            }
            if (a.equals("next-page")) {
                return paged.hasNext();
            }
        } else if (a.equals("previous-page") || a.equals("next-page")) {
            return false;
        }
        return true;
    }

    private static Consumer<MenuClick> resolveAction(Menu menu, String action, Map<String, Consumer<MenuClick>> handlers) {
        String lower = action.toLowerCase(Locale.ROOT);
        if (handlers != null && handlers.containsKey(lower)) {
            return handlers.get(lower);
        }
        switch (lower) {
            case "close":
                return click -> click.player().closeInventory();
            case "back":
                return click -> click.menu().back(click.player());
            case "refresh":
                return click -> click.menu().refresh();
            case "previous-page":
                return menu instanceof PaginatedMenu paged ? click -> paged.previousPage() : null;
            case "next-page":
                return menu instanceof PaginatedMenu paged ? click -> paged.nextPage() : null;
            case "search":
                return menu instanceof PaginatedMenu paged ? click -> SearchWidget.click(paged, click) : null;
            case "clear-search":
                return menu instanceof PaginatedMenu paged ? click -> {
                    paged.search(null);
                    paged.refresh();
                } : null;
            default:
                break;
        }
        if (lower.startsWith("command:")) {
            String command = action.substring("command:".length()).trim();
            return click -> {
                Player player = click.player();
                player.closeInventory();
                player.performCommand(command.replace("{player}", player.getName()).replaceFirst("^/", ""));
            };
        }
        return null;
    }
}
