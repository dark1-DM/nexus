package dev.nexus.menus;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.HashMap;
import java.util.Map;

/**
 * Base class for every Nexus inventory GUI.
 * <p>
 * NexusCore's menu listener cancels every click and drag involving an open menu, so items can never be
 * taken out of or put into a menu. Only the click action of the slot clicked in the menu itself runs.
 * Subclasses fill the menu in {@link #render()}, which is called on open and on {@link #refresh()}.
 * <p>
 * Navigation: a menu opened from another menu should be given that menu as its {@link #parent(Menu) parent};
 * the {@code back} action (and the {@code back} preset button) then returns to it. A menu can require a
 * permission; players without it get NexusCore's {@code gui.no-access} message instead of the menu.
 */
public abstract class Menu implements InventoryHolder {

    private final Plugin owner;
    private final Map<Integer, MenuItem> items = new HashMap<>();
    private Inventory inventory;
    private Component title;
    private final int rows;
    private Menu parent;
    private String permission;
    private String openSound;
    private Boolean bedrockForm;

    private Player viewer;
    private boolean backShown;
    private java.util.function.Function<Player, Component> titleResolver;

    protected Menu(Plugin owner, Component title, int rows) {
        this.owner = owner;
        this.title = title;
        this.rows = Math.max(1, Math.min(6, rows));
    }

    /** Fills the menu. Called before first open and on every refresh. */
    protected abstract void render();

    /** Called after the menu opens for a player. */
    protected void onOpen(Player player) {
    }

    /** Called when the player closes the menu (including when another menu replaces it). */
    protected void onClose(Player player) {
    }

    public Plugin owner() {
        return owner;
    }

    public int rows() {
        return rows;
    }

    public int size() {
        return rows * 9;
    }

    public Component title() {
        return title;
    }

    /** Changes the title; takes effect the next time the menu is opened. */
    public void setTitle(Component title) {
        this.title = title;
    }

    /**
     * Works out the title for the player the menu is first opened for (menu texts can be translated per player).
     * Set by {@link MenuTemplate#configure(Menu)}.
     */
    public void titleResolver(java.util.function.Function<Player, Component> resolver) {
        this.titleResolver = resolver;
    }

    /** Sets the menu the back button returns to. Returns this menu for chaining. */
    public Menu parent(Menu parent) {
        this.parent = parent;
        return this;
    }

    public Menu parent() {
        return parent;
    }

    public boolean hasParent() {
        return parent != null;
    }

    /** Permission needed to open this menu (null or empty for none). */
    public Menu permission(String permission) {
        this.permission = permission;
        return this;
    }

    public String permission() {
        return permission;
    }

    /** Sound played on open: a NexusCore sound name or raw sound; null uses the menus.yml default, "" for none. */
    public Menu openSound(String sound) {
        this.openSound = sound;
        return this;
    }

    /**
     * Whether Bedrock players may get this menu as a native form (when forms are enabled in NexusMenus' config.yml).
     * Null (default) follows the config; false keeps it a chest menu, e.g. for grid-shaped menus like a map.
     */
    public Menu bedrockForm(Boolean allowed) {
        this.bedrockForm = allowed;
        return this;
    }

    public Boolean bedrockForm() {
        return bedrockForm;
    }

    /** Short id used in config lists, e.g. {@code homes} for HomesMenu. */
    public String formId() {
        String name = getClass().getSimpleName();
        if (name.endsWith("Menu") && name.length() > 4) {
            name = name.substring(0, name.length() - 4);
        }
        return name.toLowerCase(java.util.Locale.ROOT);
    }

    /** Items currently rendered, by slot (read-only view). */
    public Map<Integer, MenuItem> items() {
        return java.util.Collections.unmodifiableMap(items);
    }

    /**
     * Runs the action of the item in {@code slot} as a left click by {@code player}, without an inventory event.
     * Used by the Bedrock form view. Returns false when the slot has no action.
     */
    public boolean performClick(Player player, int slot) {
        return performClick(player, slot, org.bukkit.event.inventory.ClickType.LEFT);
    }

    /** As {@link #performClick(Player, int)}, with a chosen click type. */
    public boolean performClick(Player player, int slot, org.bukkit.event.inventory.ClickType type) {
        MenuItem item = items.get(slot);
        if (item == null || item.action() == null) {
            return false;
        }
        item.action().accept(new MenuClick(player, this, slot, type, null));
        return true;
    }

    /** The player this menu was last opened for (null before the first open). Used for per-button permissions. */
    public Player viewer() {
        return viewer;
    }

    public boolean canOpen(Player player) {
        return permission == null || permission.isEmpty() || player.hasPermission(permission);
    }

    /** Opens the parent menu, or closes the inventory when there is none. */
    public void back(Player player) {
        if (parent != null) {
            parent.open(player);
        } else {
            player.closeInventory();
        }
    }

    /**
     * Opens the menu. Returns false (and tells the player) when they lack the menu's permission.
     */
    public boolean open(Player player) {
        if (!canOpen(player)) {
            if (GuiContext.messages() != null) {
                GuiContext.messages().send(player, "gui.no-access");
            }
            GuiContext.sounds().play(player, GuiContext.errorSound());
            return false;
        }
        if (parent == null) {
            parent = PanelTrail.take(player, this);
        }
        if (inventory == null) {
            if (titleResolver != null) {
                Component resolved = titleResolver.apply(player);
                if (resolved != null) {
                    title = resolved;
                }
            }
            inventory = Bukkit.createInventory(this, size(), title);
        }
        viewer = player;
        redraw();
        NexusMenus menus = NexusMenus.get();
        if (menus != null && menus.forms().open(player, this)) {
            onOpen(player);
            return true;
        }
        player.openInventory(inventory);
        GuiContext.sounds().play(player, openSound != null ? openSound : GuiContext.openSound());
        onOpen(player);
        return true;
    }

    /** Re-renders the menu contents in place for everyone viewing it. */
    public void refresh() {
        if (inventory != null) {
            redraw();
            NexusMenus menus = NexusMenus.get();
            if (menus != null) {
                menus.forms().refreshed(this);
            }
        }
    }

    private void redraw() {
        items.clear();
        backShown = false;
        render();
        if (parent != null && !backShown) {
            addFallbackBack();
        }
        ItemStack[] contents = new ItemStack[size()];
        items.forEach((slot, item) -> {
            if (slot >= 0 && slot < contents.length) {
                contents[slot] = item.item();
            }
        });
        inventory.setContents(contents);
    }

    /** Called by {@link MenuTemplate#apply} when the layout has put its own back button in. */
    void backButtonShown() {
        backShown = true;
    }

    /**
     * A menu that was opened from a panel but whose layout has no back button gets one in the first free slot of its
     * bottom row (empty, or a plain pane). Menus with a back button of their own are not touched.
     */
    private void addFallbackBack() {
        org.bukkit.configuration.ConfigurationSection preset = GuiContext.preset("back");
        if (preset == null) {
            return;
        }
        int last = size() - 9;
        for (int slot = last; slot < size(); slot++) {
            MenuItem existing = items.get(slot);
            boolean free = existing == null || (existing.action() == null && existing.item() != null
                    && existing.item().getType().name().endsWith("_STAINED_GLASS_PANE"));
            if (free) {
                items.put(slot, MenuItem.of(dev.nexus.core.item.ItemParser.parse(preset, null), click -> back(click.player())));
                return;
            }
        }
    }

    public void set(int slot, MenuItem item) {
        if (slot < 0 || slot >= size()) {
            return;
        }
        if (item == null) {
            items.remove(slot);
        } else {
            items.put(slot, item);
        }
    }

    public void set(int slot, ItemStack item, java.util.function.Consumer<MenuClick> action) {
        set(slot, new MenuItem(item, action));
    }

    public void set(int slot, ItemStack item) {
        set(slot, new MenuItem(item, null));
    }

    /** Fills every empty slot with the given item. */
    public void fillEmpty(ItemStack filler) {
        for (int i = 0; i < size(); i++) {
            items.putIfAbsent(i, MenuItem.display(filler));
        }
    }

    public MenuItem itemAt(int slot) {
        return items.get(slot);
    }

    void handleClick(MenuClick click) {
        MenuItem item = items.get(click.slot());
        if (item != null && item.action() != null) {
            item.action().accept(click);
        }
    }

    /**
     * A click on the player's own inventory (bottom half) while this menu is open. Item movement is always cancelled;
     * menus that let players pick items from their inventory (Trade offers, Mail attachments) override this.
     * Works with a single tap on Bedrock.
     */
    protected void onBottomClick(MenuClick click) {
    }

    void handleBottomClick(MenuClick click) {
        onBottomClick(click);
    }

    /** Called by the Bedrock form view when the player closes the form. */
    public void handleFormClose(Player player) {
        handleClose(player);
    }

    void handleClose(Player player) {
        onClose(player);
    }

    @Override
    public @NotNull Inventory getInventory() {
        if (inventory == null) {
            inventory = Bukkit.createInventory(this, size(), title);
        }
        return inventory;
    }
}
