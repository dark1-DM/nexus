package dev.nexus.menus.studio;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.GuiContext;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.NexusMenus;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The canvas: the menu being edited drawn slot for slot, with a toolbar in the bottom row. Menus with six rows show
 * five at a time (the scroll button moves the window).
 */
public final class StudioEditorMenu extends Menu {

    private static final int CANVAS_ROWS = 5;

    private final NexusMenus plugin;
    private final StudioSession session;
    private final MenuTemplate template;

    /** Opens the editor for {@code entry}, continuing the player's unsaved work on it if there is any. */
    public static void open(NexusMenus plugin, Player player, MenuRegistry.Entry entry, Menu parent) {
        StudioSession session = plugin.studioSession(player, entry);
        new StudioEditorMenu(plugin, session).parent(parent).open(player);
    }

    private StudioEditorMenu(NexusMenus plugin, StudioSession session) {
        this(plugin, session, MenuTemplate.from(plugin.menusConfig().getSection("menus.studio-editor")));
    }

    private StudioEditorMenu(NexusMenus plugin, StudioSession session, MenuTemplate template) {
        super(plugin, template.title(Placeholders.of("menu", session.entry().label())), template.rows());
        this.plugin = plugin;
        this.session = session;
        this.template = template;
        template.configure(this);
        if (permission() == null) {
            permission("nexus.menus.studio");
        }
    }

    @Override
    protected void render() {
        MenuTemplate view = session.preview();
        int rows = view.rows();
        if (rows <= CANVAS_ROWS) {
            session.rowOffset(0);
        } else {
            session.rowOffset(Math.min(session.rowOffset(), rows - CANVAS_ROWS));
        }
        int offset = session.rowOffset();
        Map<Integer, ConfigurationSection> statics = view.staticItems();
        Set<Integer> content = new HashSet<>(view.contentSlots());
        Player viewer = viewer();
        for (int line = 0; line < Math.min(rows, CANVAS_ROWS); line++) {
            for (int col = 0; col < 9; col++) {
                int slot = (line + offset) * 9 + col;
                int at = line * 9 + col;
                Placeholders ph = Placeholders.of("slot", slot);
                if (statics.containsKey(slot)) {
                    set(at, button(statics.get(slot), ph, viewer), click -> editSlot(click.player(), slot));
                } else if (content.contains(slot)) {
                    set(at, marker(Material.LIGHT_BLUE_STAINED_GLASS_PANE, "studio.content-name", "studio.content-lore", ph, viewer), click -> {
                        plugin.messages().send(click.player(), "studio.content-slot");
                        GuiContext.sounds().play(click.player(), GuiContext.errorSound());
                    });
                } else {
                    set(at, marker(Material.WHITE_STAINED_GLASS_PANE, "studio.empty-name", "studio.empty-lore", ph, viewer), click -> editSlot(click.player(), slot));
                }
            }
        }
        int first = offset + 1;
        int last = Math.min(rows, offset + CANVAS_ROWS);
        MenuCustomization draft = session.draft();
        Placeholders ph = Placeholders.create()
                .add("undo", session.undoSteps()).add("redo", session.redoSteps())
                .add("title", draft.title() != null ? draft.title() : plugin.messages().text("studio.none", "none", viewer))
                .add("rows", rows).add("from", first).add("to", last)
                .parsed("status", plugin.messages().text(session.dirty() ? "studio.status-unsaved" : "studio.status-saved", "", viewer));
        java.util.Map<String, Consumer<MenuClick>> actions = new java.util.HashMap<>();
        actions.put("back", this::back);
        actions.put("undo", click -> {
            if (session.undo()) {
                refresh();
            }
        });
        actions.put("redo", click -> {
            if (session.redo()) {
                refresh();
            }
        });
        actions.put("title", this::askTitle);
        actions.put("rows", this::cycleRows);
        if (rows > CANVAS_ROWS) {
            actions.put("scroll", click -> {
                session.rowOffset(session.rowOffset() == 0 ? rows - CANVAS_ROWS : 0);
                refresh();
            });
        }
        if (rows <= CANVAS_ROWS) {
            actions.put("backups", click -> StudioEditor.openBackups(plugin, click.player(), session, this));
        }
        actions.put("reset", this::confirmReset);
        actions.put("save", this::save);
        template.apply(this, ph, actions);
    }

    private ItemStack marker(Material material, String nameKey, String loreKey, Placeholders ph, Player viewer) {
        return ItemBuilder.of(material).name(plugin.messages().get(nameKey, ph, viewer))
                .loreComponents(plugin.messages().lines(loreKey, ph, viewer)).build();
    }

    private ItemStack button(ConfigurationSection def, Placeholders ph, Player viewer) {
        // The tooltip of filler panes is hidden for players; the editor needs it to show the slot hint.
        MemoryConfiguration copy = new MemoryConfiguration();
        for (String key : def.getKeys(false)) {
            copy.set(key, def.get(key));
        }
        copy.set("hide-tooltip", false);
        ItemStack stack = dev.nexus.core.item.ItemParser.parse(copy, Placeholders.create());
        if (stack == null) {
            stack = new ItemStack(Material.BARRIER);
        }
        ItemBuilder builder = ItemBuilder.from(stack);
        if (def.getString("name", "").isBlank() && !def.contains("preset")) {
            builder.name(plugin.messages().get("studio.empty-name", ph, viewer));
        }
        for (var line : plugin.messages().lines("studio.slot-hint", ph, viewer)) {
            builder.addLoreComponent(line);
        }
        return builder.build();
    }

    private void editSlot(Player player, int slot) {
        new StudioSlotMenu(plugin, session, slot).parent(this).open(player);
    }

    private void back(MenuClick click) {
        if (session.dirty()) {
            plugin.messages().send(click.player(), "studio.unsaved", Placeholders.of("menu", session.entry().path()));
        } else {
            plugin.dropStudioSession(click.player(), session.entry());
        }
        Menu parent = parent();
        if (parent != null) {
            parent.open(click.player());
        } else {
            click.player().closeInventory();
        }
    }

    private void askTitle(MenuClick click) {
        ChatPrompt.ask(plugin, plugin.messages(), click.player(), "studio.prompt-title", this, text -> {
            try {
                boolean reset = text.equalsIgnoreCase("reset");
                session.change(session.draft().withTitle(reset ? null : text));
            } catch (MenuCustomization.Invalid e) {
                plugin.messages().send(click.player(), "studio.invalid", Placeholders.of("reason", e.getMessage()));
            }
            return true;
        });
    }

    /** Next size up; from six rows, back to the smallest size that still holds everything the plugin draws itself. */
    private void cycleRows(MenuClick click) {
        int current = session.preview().rows();
        int original = MenuTemplate.preview(session.entry().section(), MenuCustomization.EMPTY).rows();
        int start = current < 6 ? current + 1 : 1;
        for (int candidate = start; candidate <= 6; candidate++) {
            MenuCustomization next = session.draft().withRows(candidate == original ? null : candidate);
            if (MenuTemplate.preview(session.entry().section(), next).rows() == candidate) {
                session.change(next);
                refresh();
                return;
            }
        }
        plugin.messages().send(click.player(), "studio.invalid", Placeholders.of("reason", "no other size fits"));
    }

    private void confirmReset(MenuClick click) {
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().text("studio.confirm-reset", "Remove every change to this menu?", click.player()))
                .parent(this)
                .onConfirm(p -> StudioEditor.reset(plugin, p, session, () -> open(p)))
                .open(click.player());
    }

    private void save(MenuClick click) {
        if (!session.dirty()) {
            plugin.messages().send(click.player(), "studio.nothing-to-save");
            return;
        }
        StudioEditor.save(plugin, click.player(), session, this::refresh);
    }
}
