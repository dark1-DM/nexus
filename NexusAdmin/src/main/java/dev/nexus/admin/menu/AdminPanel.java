package dev.nexus.admin.menu;

import dev.nexus.admin.AdminActions;
import dev.nexus.admin.NexusAdmin;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.item.ItemParser;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A dashboard menu defined in NexusAdmin's menus.yml (the dashboard, the sections and a player's page). Buttons can
 * open other menus, run commands as the admin (after chat prompts and a confirmation), or use the built-in actions.
 */
public class AdminPanel extends Menu {

    private static final Pattern PH = Pattern.compile("<ph_([a-z0-9_]+)>");

    protected final NexusAdmin plugin;
    protected final String id;
    protected final MenuTemplate template;
    /** The player whose page this is, or null for the dashboard and the sections. */
    protected final OfflinePlayer target;

    public AdminPanel(NexusAdmin plugin, String id, OfflinePlayer target) {
        this(plugin, id, target, MenuTemplate.from(plugin.menus().getSection("menus." + id)));
    }

    private AdminPanel(NexusAdmin plugin, String id, OfflinePlayer target, MenuTemplate template) {
        super(plugin, template.title(titlePlaceholders(target)), template.rows());
        this.plugin = plugin;
        this.id = id;
        this.target = target;
        this.template = template;
        template.configure(this);
    }

    private static Placeholders titlePlaceholders(OfflinePlayer target) {
        return Placeholders.create().add("target", target == null ? "" : name(target));
    }

    /** True when menus.yml has a menu with this id. */
    public static boolean exists(NexusAdmin plugin, String id) {
        return plugin.menus().getSection("menus." + id) != null;
    }

    /** The plugin a menu needs that is not running, or null when it can open. */
    public static String missingPlugin(NexusAdmin plugin, String id) {
        String requires = plugin.menus().getString("menus." + id + ".requires", "").trim();
        return requires.isEmpty() || NexusAdmin.running(requires) ? null : requires;
    }

    @Override
    public boolean open(Player player) {
        String missing = missingPlugin(plugin, id);
        if (missing != null) {
            plugin.messages().send(player, "not-installed", Placeholders.of("plugin", missing));
            return false;
        }
        return super.open(player);
    }

    public static String name(OfflinePlayer p) {
        return p.getName() != null ? p.getName() : p.getUniqueId().toString().substring(0, 8);
    }

    public String id() {
        return id;
    }

    public OfflinePlayer target() {
        return target;
    }

    @Override
    protected void render() {
        ConfigurationSection items = template.section().getConfigurationSection("items");
        Placeholders ph = placeholders(items);
        Map<String, Consumer<MenuClick>> handlers = new HashMap<>();
        List<ConfigurationSection> missing = new ArrayList<>();
        if (items != null) {
            for (String key : items.getKeys(false)) {
                ConfigurationSection def = items.getConfigurationSection(key);
                if (def == null) {
                    continue;
                }
                String action = def.getString("action", "").trim();
                String requires = def.getString("requires", "").trim();
                if (!requires.isEmpty() && !NexusAdmin.running(requires)) {
                    missing.add(def);
                    continue;
                }
                if (!action.isEmpty()) {
                    Consumer<MenuClick> handler = AdminActions.handler(plugin, this, action, def);
                    if (handler != null) {
                        handlers.put(action.toLowerCase(Locale.ROOT), handler);
                    }
                }
            }
        }
        template.apply(this, ph, handlers);
        // Buttons whose plugin is missing: the 'not-installed' item, without an action.
        for (ConfigurationSection def : missing) {
            ConfigurationSection look = plugin.menus().getSection("not-installed");
            ItemStack stack = look == null ? null : ItemParser.parse(look,
                    Placeholders.create().add("plugin", def.getString("requires")));
            for (int slot : slotsOf(def)) {
                set(slot, stack, null);
            }
        }
    }

    /** The slots an item of the template is placed in (its layout character and/or slot numbers). */
    protected List<Integer> slotsOf(ConfigurationSection def) {
        List<Integer> slots = new ArrayList<>();
        if (def.getName().length() == 1) {
            slots.addAll(template.slots(def.getName().charAt(0)));
        }
        if (def.isInt("slot")) {
            slots.add(def.getInt("slot"));
        }
        for (Object o : def.getList("slots", List.of())) {
            if (o instanceof Number n) {
                slots.add(n.intValue());
            }
        }
        return slots;
    }

    /** Values for the text: target, status, debug and every {@code <ph_...>} used in the items. */
    protected Placeholders placeholders(ConfigurationSection items) {
        Placeholders ph = Placeholders.create();
        String on = plugin.messages().file().getString("yes", "yes");
        String off = plugin.messages().file().getString("no", "no");
        ph.parsed("debug", plugin.nexus().logger().isDebug() ? on : off);
        if (target != null) {
            ph.add("target", name(target));
            ph.parsed("status", target.isOnline() ? plugin.messages().file().getString("online", "<#5CE1A0>online")
                    : plugin.messages().file().getString("offline", "<gray>offline"));
        }
        OfflinePlayer context = target != null ? target : viewer();
        for (String id : placeholderIds(items)) {
            ph.add("ph_" + id, resolve(context, id));
        }
        return ph;
    }

    /** A Nexus placeholder as plain text ("-" when nobody answers). */
    protected String resolve(OfflinePlayer context, String id) {
        String value;
        try {
            value = plugin.nexus().placeholders().resolve(context, id);
        } catch (RuntimeException e) {
            value = null;
        }
        return value == null || value.isBlank() ? "-" : NexusAdmin.plain(value);
    }

    static Set<String> placeholderIds(ConfigurationSection section) {
        Set<String> ids = new LinkedHashSet<>();
        if (section != null) {
            collect(section, ids);
        }
        return ids;
    }

    private static void collect(ConfigurationSection section, Set<String> ids) {
        for (String key : section.getKeys(false)) {
            Object v = section.get(key);
            if (v instanceof ConfigurationSection s) {
                collect(s, ids);
            } else if (v instanceof List<?> list) {
                for (Object o : list) {
                    find(String.valueOf(o), ids);
                }
            } else if (v instanceof String s) {
                find(s, ids);
            }
        }
    }

    private static void find(String text, Set<String> ids) {
        Matcher m = PH.matcher(text);
        while (m.find()) {
            ids.add(m.group(1));
        }
    }

    /** The target if they are online right now, otherwise null (and the viewer is told). */
    public Player onlineTarget(Player viewer) {
        Player online = target == null ? null : Bukkit.getPlayer(target.getUniqueId());
        if (online == null && target != null) {
            plugin.messages().send(viewer, "player-offline", Placeholders.of("player", name(target)));
        }
        return online;
    }
}
