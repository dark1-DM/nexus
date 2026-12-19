package dev.nexus.menus.studio;

import dev.nexus.core.item.ItemParser;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.GuiContext;
import dev.nexus.menus.IconPickerMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.NexusMenus;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Edits one button of the menu being designed. Every change goes through {@link StudioSession#change}, so each one
 * can be undone from the editor, and is validated before it is accepted.
 */
public final class StudioSlotMenu extends Menu {

    private final NexusMenus plugin;
    private final StudioSession session;
    private final int slot;
    private final MenuTemplate template;

    public StudioSlotMenu(NexusMenus plugin, StudioSession session, int slot) {
        this(plugin, session, slot, MenuTemplate.from(plugin.menusConfig().getSection("menus.studio-slot")));
    }

    private StudioSlotMenu(NexusMenus plugin, StudioSession session, int slot, MenuTemplate template) {
        super(plugin, template.title(Placeholders.of("slot", slot)), template.rows());
        this.plugin = plugin;
        this.session = session;
        this.slot = slot;
        this.template = template;
        template.configure(this);
        if (permission() == null) {
            permission("nexus.menus.studio");
        }
    }

    /** The button as it stands in the draft, or as the plugin defines it, or a fresh one. */
    private Map<String, Object> current() {
        MenuCustomization.SlotEdit edit = session.draft().slot(slot);
        if (edit != null && !edit.removed()) {
            return new LinkedHashMap<>(edit.item());
        }
        ConfigurationSection def = session.preview().staticItems().get(slot);
        return StudioItems.editable(def, plugin.messages().text("studio.new-button", "<white>New button", viewer()));
    }

    private boolean commit(Player player, Map<String, Object> item) {
        try {
            session.change(session.draft().withSlot(slot, MenuCustomization.SlotEdit.button(item)));
            return true;
        } catch (MenuCustomization.Invalid e) {
            plugin.messages().send(player, "studio.invalid", Placeholders.of("reason", e.getMessage()));
            GuiContext.sounds().play(player, GuiContext.errorSound());
            return false;
        }
    }

    @Override
    protected void render() {
        Map<String, Object> item = current();
        Player viewer = viewer();
        String none = plugin.messages().text("studio.none", "none", viewer);
        List<?> lore = item.get("lore") instanceof List<?> l ? l : List.of();
        boolean glow = Boolean.TRUE.equals(item.get("glow"));
        Placeholders ph = Placeholders.create()
                .add("slot", slot)
                .add("material", item.get("material"))
                .add("name", item.getOrDefault("name", none))
                .add("lines", lore.size())
                .add("action", item.getOrDefault("action", none))
                .add("permission", item.getOrDefault("permission", none))
                .add("model", item.getOrDefault("custom-model-data", none))
                .add("sound", item.getOrDefault("sound", none))
                .add("conditions", item.get("visible-if") instanceof List<?> c && !c.isEmpty()
                        ? String.join("; ", c.stream().map(String::valueOf).toList()) : none)
                .parsed("status", plugin.messages().text(glow ? "studio.status-saved" : "studio.status-default", "", viewer));
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("pick-icon", click -> IconPickerMenu.create(plugin, null, ItemParser.parseMaterial(String.valueOf(item.get("material"))),
                null, (player, material) -> {
                    Map<String, Object> next = current();
                    next.put("material", material.name());
                    commit(player, next);
                    open(player);
                }).parent(this).open(click.player()));
        actions.put("type-material", click -> prompt(click, "studio.prompt-material", text -> {
            Material m = ItemParser.parseMaterial(text);
            if (m == null) {
                throw new MenuCustomization.Invalid("not an item: " + text);
            }
            return with("material", m.name());
        }));
        actions.put("edit-name", click -> prompt(click, "studio.prompt-name", text -> with("name", text)));
        actions.put("add-lore", click -> prompt(click, "studio.prompt-lore", text -> {
            Map<String, Object> next = current();
            List<String> lines = new ArrayList<>(next.get("lore") instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of());
            lines.add(text);
            next.put("lore", lines);
            return next;
        }));
        actions.put("remove-lore", click -> {
            Map<String, Object> next = current();
            List<String> lines = new ArrayList<>(next.get("lore") instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of());
            if (!lines.isEmpty()) {
                lines.remove(lines.size() - 1);
                put(next, "lore", lines.isEmpty() ? null : lines);
                if (commit(click.player(), next)) {
                    refresh();
                }
            }
        });
        actions.put("clear-lore", click -> {
            Map<String, Object> next = current();
            next.remove("lore");
            if (commit(click.player(), next)) {
                refresh();
            }
        });
        actions.put("toggle-glow", click -> {
            Map<String, Object> next = current();
            put(next, "glow", glow ? null : Boolean.TRUE);
            if (commit(click.player(), next)) {
                refresh();
            }
        });
        actions.put("edit-action", click -> prompt(click, "studio.prompt-action", text -> with("action", text)));
        actions.put("edit-permission", click -> prompt(click, "studio.prompt-permission",
                text -> with("permission", text.equalsIgnoreCase("none") ? null : text)));
        actions.put("edit-model", click -> prompt(click, "studio.prompt-model", text -> {
            if (text.equalsIgnoreCase("none")) {
                return with("custom-model-data", null);
            }
            try {
                return with("custom-model-data", Integer.parseInt(text.trim()));
            } catch (NumberFormatException e) {
                throw new MenuCustomization.Invalid("custom model data must be a whole number");
            }
        }));
        actions.put("edit-sound", click -> prompt(click, "studio.prompt-sound",
                text -> with("sound", text.equalsIgnoreCase("none") ? null : text)));
        actions.put("add-condition", click -> prompt(click, "studio.prompt-condition", text -> {
            Map<String, Object> next = current();
            List<String> rules = new ArrayList<>(next.get("visible-if") instanceof List<?> l ? l.stream().map(String::valueOf).toList() : List.of());
            rules.add(text.trim());
            next.put("visible-if", rules);
            return next;
        }));
        actions.put("clear-conditions", click -> {
            Map<String, Object> next = current();
            next.remove("visible-if");
            if (commit(click.player(), next)) {
                refresh();
            }
        });
        actions.put("revert-slot", click -> {
            session.change(session.draft().withSlot(slot, null));
            refresh();
        });
        actions.put("remove-slot", click -> {
            session.change(session.draft().withSlot(slot, MenuCustomization.SlotEdit.remove()));
            back(click.player());
        });
        template.apply(this, ph, actions);
        set(template.slots('p').isEmpty() ? 4 : template.slots('p').get(0), StudioItems.stack(item, null));
    }

    private Map<String, Object> with(String key, Object value) {
        Map<String, Object> next = current();
        put(next, key, value);
        return next;
    }

    private static void put(Map<String, Object> map, String key, Object value) {
        if (value == null) {
            map.remove(key);
        } else {
            map.put(key, value);
        }
    }

    /** Asks in chat, applies the answer through {@code change}, and reports a rejected value instead of dropping it. */
    private void prompt(MenuClick click, String promptKey, Function<String, Map<String, Object>> change) {
        ChatPrompt.ask(plugin, plugin.messages(), click.player(), promptKey, this, text -> {
            try {
                commit(click.player(), change.apply(text));
            } catch (MenuCustomization.Invalid e) {
                plugin.messages().send(click.player(), "studio.invalid", Placeholders.of("reason", e.getMessage()));
            }
            return true;
        });
    }
}
