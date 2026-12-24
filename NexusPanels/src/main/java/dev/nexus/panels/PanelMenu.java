package dev.nexus.panels;

import dev.nexus.core.item.ItemParser;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PanelTrail;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * A menu defined in menus.yml whose texts are filled with numbers the subclass collects. Buttons can use these actions:
 * <ul>
 *   <li>{@code open:<panel>} opens another panel of this plugin (with this one as its back target),</li>
 *   <li>{@code cmd:<command>} runs a command as the viewer; {player} is the name of the player the panel is about,</li>
 *   <li>{@code refresh} reads the numbers again.</li>
 * </ul>
 * A button can say {@code requires: NexusBank} (shown as "not installed" without that plugin) and {@code self-only: true}
 * (no click when the panel shows somebody else).
 */
public abstract class PanelMenu extends Menu {

    protected final NexusPanels plugin;
    protected final String id;
    protected final MenuTemplate template;
    private BukkitTask ticker;

    protected PanelMenu(NexusPanels plugin, String id, Placeholders title) {
        this(plugin, id, MenuTemplate.from(plugin.menus().getSection("menus." + id)), title);
    }

    private PanelMenu(NexusPanels plugin, String id, MenuTemplate template, Placeholders title) {
        super(plugin, template.title(title), template.rows());
        this.plugin = plugin;
        this.id = id;
        this.template = template;
        template.configure(this);
    }

    /** Text values for the menu's items. Runs on every redraw, so it must not block. */
    protected abstract Placeholders values();

    /** Buttons with their own code, by the action name used in menus.yml. */
    protected Map<String, Consumer<MenuClick>> actions() {
        return Map.of();
    }

    /** The name {player} stands for in commands, or null when the panel is not about one player. */
    protected String subjectName() {
        return null;
    }

    /** False when the buttons that act for the viewer ({@code self-only}) must not work, e.g. when looking at someone else. */
    protected boolean isSelf() {
        return true;
    }

    /** Which panel this is, for the tab row. Null for panels that are not part of a tab group. */
    protected NexusPanels.Kind kind() {
        return null;
    }

    /** False for a panel that must not show the tab row, e.g. someone else's profile. */
    protected boolean showTabs() {
        return true;
    }

    /** Extra items placed after the template, e.g. one per entry of a list. */
    protected void renderExtra() {
    }

    @Override
    protected final void render() {
        ConfigurationSection items = template.section().getConfigurationSection("items");
        Map<String, Consumer<MenuClick>> handlers = new HashMap<>(actions());
        List<ConfigurationSection> missing = new ArrayList<>();
        if (items != null) {
            for (String key : items.getKeys(false)) {
                ConfigurationSection def = items.getConfigurationSection(key);
                if (def == null) {
                    continue;
                }
                String requires = def.getString("requires", "").trim();
                if (!requires.isEmpty() && !Bukkit.getPluginManager().isPluginEnabled(requires)) {
                    missing.add(def);
                    continue;
                }
                if (def.getBoolean("self-only", false) && !isSelf()) {
                    continue;
                }
                String action = def.getString("action", "").trim();
                Consumer<MenuClick> generic = generic(action);
                if (generic != null) {
                    handlers.put(action, generic);
                }
            }
        }
        template.apply(this, values(), handlers);
        for (ConfigurationSection def : missing) {
            ConfigurationSection look = plugin.menus().getSection("not-installed");
            ItemStack stack = look == null ? null : ItemParser.parse(look, Placeholders.create().add("plugin", def.getString("requires")));
            for (int slot : slotsOf(def)) {
                set(slot, stack, null);
            }
        }
        Player viewer = viewer();
        if (viewer != null) {
            PanelBar.header(plugin, this, template, viewer);
            if (kind() != null && showTabs()) {
                PanelBar.tabs(plugin, this, template, kind(), viewer);
            }
        }
        renderExtra();
    }

    private Consumer<MenuClick> generic(String action) {
        String lower = action.toLowerCase(Locale.ROOT);
        if (lower.startsWith("cmd:")) {
            String command = action.substring(4).trim();
            return click -> run(click.player(), command);
        }
        if (lower.startsWith("open:")) {
            String target = action.substring(5).trim();
            return click -> plugin.open(target, click.player(), this);
        }
        if (lower.equals("refresh")) {
            return click -> refresh();
        }
        return null;
    }

    /** Runs a command for the player; a menu that command opens gets a back button to this panel. */
    protected void run(Player player, String command) {
        String name = subjectName();
        String line = name == null ? command : command.replace("{player}", name);
        PanelTrail.mark(player, this);
        player.performCommand(line);
    }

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

    @Override
    protected void onOpen(Player player) {
        int seconds = plugin.settingsFile().getInt("refresh-seconds", 10);
        if (seconds <= 0 || ticker != null) {
            return;
        }
        ticker = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (viewer() == null || !viewer().isOnline() || viewer().getOpenInventory().getTopInventory().getHolder(false) != this) {
                stopTicker();
                return;
            }
            refresh();
        }, seconds * 20L, seconds * 20L);
    }

    @Override
    protected void onClose(Player player) {
        stopTicker();
    }

    private void stopTicker() {
        if (ticker != null) {
            ticker.cancel();
            ticker = null;
        }
    }

    /** Redraws on the main thread once data arrived from a worker thread (if the panel is still the player's open menu). */
    protected final void refreshLater() {
        Bukkit.getScheduler().runTask(plugin, () -> {
            Player v = viewer();
            if (v != null && v.isOnline() && v.getOpenInventory().getTopInventory().getHolder(false) == this) {
                refresh();
            }
        });
    }
}
