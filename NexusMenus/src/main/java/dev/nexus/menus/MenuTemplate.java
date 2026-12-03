package dev.nexus.menus;

import dev.nexus.core.item.ItemBuilder;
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
 */
public final class MenuTemplate {

    private final String title;
    private final List<String> layout;
    private final ConfigurationSection items;
    private final ConfigurationSection root;

    private MenuTemplate(ConfigurationSection root) {
        this.root = root;
        this.title = root.getString("title", "Menu");
        List<String> rows = new ArrayList<>();
        for (String row : root.getStringList("layout")) {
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
        this.layout = Collections.unmodifiableList(rows);
        this.items = root.getConfigurationSection("items");
    }

    public static MenuTemplate from(ConfigurationSection section) {
        if (section == null) {
            throw new IllegalArgumentException("Menu configuration section is missing");
        }
        return new MenuTemplate(section);
    }

    public int rows() {
        return layout.size();
    }

    public Component title(Placeholders placeholders) {
        String text = placeholders == null ? title : placeholders.applyBraces(title);
        return TextFormatter.parse(text, placeholders == null ? new TagResolver[0] : placeholders.toResolvers());
    }

    /** Applies the menu-level settings (permission, open sound) to a menu. */
    public <M extends Menu> M configure(M menu) {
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
        return ItemParser.parse(root.getConfigurationSection(path), placeholders);
    }

    public ItemBuilder itemBuilder(String path, Placeholders placeholders) {
        return ItemParser.builder(root.getConfigurationSection(path), placeholders);
    }

    /**
     * Places the template's static items in the menu.
     *
     * @param handlers handlers for custom action names (may be empty or null)
     */
    public void apply(Menu menu, Placeholders placeholders, Map<String, Consumer<MenuClick>> handlers) {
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
        }
        for (String key : items.getKeys(false)) {
            ConfigurationSection def = items.getConfigurationSection(key);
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
            if (!permission.isEmpty() && !hasPermission(menu.viewer(), permission)) {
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
            boolean available = isAvailable(menu, action);
            ItemStack stack = null;
            Consumer<MenuClick> handler = null;
            if (available || effective.getBoolean("show-when-unavailable", false)) {
                stack = ItemParser.parse(def, ph);
                handler = available && !action.isEmpty() ? resolveAction(menu, action, handlers) : null;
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
