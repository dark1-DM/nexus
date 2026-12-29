package dev.nexus.menus.bedrock;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.event.inventory.ClickType;
import java.util.EnumMap;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Optional native-form view of Nexus menus for Bedrock players.
 * <p>
 * When enabled ({@code bedrock.forms: true}) and the player joined through Floodgate, a menu opens as a form instead
 * of a chest: every item with a click action becomes a button (in slot order, labelled with the item's name and first
 * lore line), items without an action become the form's text. A {@link ConfirmMenu} becomes a yes/no dialog. Pressing
 * a button runs exactly the same action a chest click would, so permissions, prices and confirmations are unchanged.
 * After the action, the form for whatever menu it opened is shown; if it only refreshed the menu (paging, toggles),
 * the refreshed form is shown again; otherwise the form stays closed.
 * <p>
 * Chat prompts ({@code chatInput().request}) become a text-field form for Bedrock players too.
 */
public final class BedrockForms {

    private static final int MAX_CONTENT_LINES = 14;

    private final Plugin plugin;
    private final NexusAPI nexus;
    private volatile FormBridge bridge;
    private volatile boolean enabled;
    private volatile Set<String> chestOnly = Set.of();
    private volatile String confirmText = "Confirm";
    private volatile String cancelText = "Cancel";
    private volatile String inputTitle = "Nexus";
    private volatile Map<ClickType, String> clickTexts = clickTexts(null);
    private volatile String choiceBackText = "Back";

    /** Per player: the menu whose button is being handled right now. */
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();

    private static final class Pending {
        final Menu menu;
        boolean opened;
        boolean refreshed;

        Pending(Menu menu) {
            this.menu = menu;
        }
    }

    public BedrockForms(Plugin plugin, NexusAPI nexus) {
        this.plugin = plugin;
        this.nexus = nexus;
    }

    /** Applies the {@code bedrock} section of config.yml and (un)installs the chat prompt presenter. */
    public void configure(ConfigurationSection section) {
        enabled = section != null && section.getBoolean("forms", false);
        Set<String> ids = new HashSet<>();
        if (section != null) {
            section.getStringList("chest-only").forEach(id -> ids.add(id.toLowerCase(Locale.ROOT)));
            confirmText = section.getString("confirm-button", "Confirm");
            cancelText = section.getString("cancel-button", "Cancel");
            inputTitle = section.getString("input-title", "Nexus");
            choiceBackText = section.getString("click-buttons.back", "Back");
        }
        chestOnly = Set.copyOf(ids);
        clickTexts = clickTexts(section);
        if (enabled && bridge == null && plugin.getServer().getPluginManager().isPluginEnabled("floodgate")) {
            try {
                bridge = new FloodgateFormBridge(plugin);
            } catch (LinkageError e) {
                plugin.getLogger().log(Level.WARNING, "Floodgate is installed but its form API could not be loaded; "
                        + "Bedrock players keep chest menus.", e);
            }
        }
        if (enabled && bridge == null) {
            plugin.getLogger().info("bedrock.forms is on but Floodgate is not installed; Bedrock players keep chest menus.");
        }
        nexus.chatInput().setPresenter(enabled ? this::presentPrompt : null);
    }

    /** Replaces the form backend (tests, or another Bedrock bridge). */
    public void setBridge(FormBridge bridge) {
        this.bridge = bridge;
    }

    public boolean isEnabled() {
        return enabled && bridge != null;
    }

    /** True when this player gets forms for this menu. */
    public boolean usesForm(Player player, Menu menu) {
        FormBridge b = bridge;
        if (!enabled || b == null) {
            return false;
        }
        if (Boolean.FALSE.equals(menu.bedrockForm()) || chestOnly.contains(menu.formId())) {
            return false;
        }
        if (player.hasPermission("nexus.menus.bedrock-chest")) {
            return false;
        }
        return b.isBedrock(player);
    }

    /**
     * Called by {@link Menu#open(Player)} after the menu was rendered. Returns true when a form was sent instead of
     * the chest menu.
     */
    public boolean open(Player player, Menu menu) {
        if (!usesForm(player, menu)) {
            return false;
        }
        Pending current = pending.get(player.getUniqueId());
        if (current != null) {
            current.opened = true;
        }
        // A chest menu may still be open from before forms were enabled.
        var top = player.getOpenInventory().getTopInventory();
        if (top != null && top.getHolder(false) instanceof Menu) {
            player.closeInventory();
        }
        boolean sent = menu instanceof ConfirmMenu confirm ? sendConfirm(player, confirm) : sendButtons(player, menu);
        if (!sent && current != null) {
            current.opened = false;
        }
        return sent;
    }

    /** Called by {@link Menu#refresh()}: a button that only refreshed its menu shows the refreshed form again. */
    public void refreshed(Menu menu) {
        for (Pending p : pending.values()) {
            if (p.menu == menu) {
                p.refreshed = true;
            }
        }
    }

    private boolean sendButtons(Player player, Menu menu) {
        List<Integer> slots = new ArrayList<>();
        List<String> buttons = new ArrayList<>();
        List<String> content = new ArrayList<>();
        for (Map.Entry<Integer, MenuItem> entry : new TreeMap<>(menu.items()).entrySet()) {
            MenuItem item = entry.getValue();
            Label label = label(item.item());
            if (label == null) {
                continue;
            }
            if (item.action() != null) {
                slots.add(entry.getKey());
                buttons.add(label.lore.isEmpty() ? label.name : label.name + "\n§7" + label.lore.getFirst());
            } else if (content.size() < MAX_CONTENT_LINES) {
                content.add("§f" + label.name);
                for (String line : label.lore) {
                    if (content.size() >= MAX_CONTENT_LINES) {
                        break;
                    }
                    content.add("  §7" + line);
                }
            }
        }
        String title = TextFormatter.toBedrock(menu.title());
        return bridge.sendButtons(player, title, String.join("\n", content), buttons,
                index -> {
                    if (index >= 0 && index < slots.size()) {
                        press(player, menu, slots.get(index));
                    }
                },
                () -> menu.handleFormClose(player));
    }

    private boolean sendConfirm(Player player, ConfirmMenu menu) {
        String question = TextFormatter.toBedrock(menu.question());
        return bridge.sendModal(player, TextFormatter.toBedrock(menu.title()), question, "§a" + confirmText, "§c" + cancelText,
                yes -> {
                    if (!player.isOnline()) {
                        return;
                    }
                    run(player, menu, () -> {
                        if (yes) {
                            menu.confirm(player);
                        } else {
                            menu.cancel(player);
                        }
                    });
                },
                () -> menu.handleFormClose(player));
    }

    private void press(Player player, Menu menu, int slot) {
        if (!player.isOnline() || !menu.canOpen(player)) {
            return;
        }
        MenuItem item = menu.items().get(slot);
        if (item != null && !item.also().isEmpty() && sendChoices(player, menu, slot, item)) {
            return;
        }
        click(player, menu, slot, ClickType.LEFT);
    }

    private void click(Player player, Menu menu, int slot, ClickType type) {
        run(player, menu, () -> {
            nexus.sounds().play(player, "click");
            menu.performClick(player, slot, type);
        });
    }

    /** A second form for a button that does more than one thing: which click is meant. */
    private boolean sendChoices(Player player, Menu menu, int slot, MenuItem item) {
        Label label = label(item.item());
        if (label == null) {
            return false;
        }
        List<ClickType> types = new ArrayList<>();
        types.add(ClickType.LEFT);
        types.addAll(item.also());
        List<String> buttons = new ArrayList<>();
        for (ClickType type : types) {
            buttons.add(clickTexts.getOrDefault(type, type.name()));
        }
        buttons.add(choiceBackText);
        return bridge.sendButtons(player, label.name, String.join("\n", label.lore), buttons,
                index -> {
                    if (!player.isOnline() || !menu.canOpen(player)) {
                        return;
                    }
                    // Anything else, or a button that changed meanwhile, goes back to the menu.
                    if (index >= 0 && index < types.size() && menu.items().get(slot) == item) {
                        click(player, menu, slot, types.get(index));
                    } else {
                        open(player, menu);
                    }
                },
                () -> menu.handleFormClose(player));
    }

    private static Map<ClickType, String> clickTexts(ConfigurationSection section) {
        Map<ClickType, String> out = new EnumMap<>(ClickType.class);
        out.put(ClickType.LEFT, text(section, "left", "Tap"));
        out.put(ClickType.RIGHT, text(section, "right", "Right click"));
        out.put(ClickType.SHIFT_LEFT, text(section, "shift", "Shift click"));
        out.put(ClickType.SHIFT_RIGHT, text(section, "shift-right", "Shift + right click"));
        return out;
    }

    private static String text(ConfigurationSection section, String key, String fallback) {
        return section == null ? fallback : section.getString("click-buttons." + key, fallback);
    }

    private void run(Player player, Menu menu, Runnable action) {
        Pending p = new Pending(menu);
        pending.put(player.getUniqueId(), p);
        try {
            action.run();
        } catch (RuntimeException e) {
            menu.owner().getLogger().log(Level.SEVERE, "Error handling form button in " + menu.getClass().getSimpleName(), e);
        } finally {
            pending.remove(player.getUniqueId(), p);
        }
        if (!p.opened && p.refreshed && player.isOnline()) {
            open(player, menu);
        }
    }

    private boolean presentPrompt(Player player, String promptText, int timeoutSeconds) {
        FormBridge b = bridge;
        if (b == null || !b.isBedrock(player) || player.hasPermission("nexus.menus.bedrock-chest")) {
            return false;
        }
        String label = promptText == null ? "" : TextFormatter.toBedrock(TextFormatter.parse(promptText));
        return b.sendInput(player, inputTitle, label, "",
                text -> {
                    if (text.isBlank()) {
                        nexus.chatInput().cancel(player);
                    } else {
                        nexus.chatInput().submit(player, text);
                    }
                },
                () -> nexus.chatInput().cancel(player));
    }

    private record Label(String name, List<String> lore) {
    }

    /** Plain button text for an item; null for fillers and nameless panes. */
    private static Label label(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return null;
        }
        ItemMeta meta = item.getItemMeta();
        if (meta != null && meta.isHideTooltip()) {
            return null;
        }
        Component nameComponent = meta != null && meta.hasDisplayName() ? meta.displayName() : item.effectiveName();
        String name = TextFormatter.toBedrock(nameComponent).strip();
        if (TextFormatter.plain(nameComponent).isBlank()) {
            return null;
        }
        List<String> lore = new ArrayList<>();
        if (meta != null && meta.hasLore() && meta.lore() != null) {
            for (Component line : meta.lore()) {
                String text = TextFormatter.plain(line).strip();
                if (!text.isEmpty()) {
                    lore.add(text);
                }
            }
        }
        return new Label(name, lore);
    }
}
