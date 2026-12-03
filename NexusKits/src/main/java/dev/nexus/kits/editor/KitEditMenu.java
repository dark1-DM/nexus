package dev.nexus.kits.editor;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.util.TimeFormatter;
import dev.nexus.kits.Kit;
import dev.nexus.kits.NexusKits;
import dev.nexus.kits.menu.KitPreviewMenu;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.IconPickerMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Edits one kit in game: items, name, description, icon, cooldown, price, permission, one-time, first-join,
 * available from/until, preview and delete. Every change is written to kits.yml straight away.
 */
public final class KitEditMenu extends Menu {

    private final NexusKits plugin;
    private final MenuTemplate template;
    private final String kitId;

    public KitEditMenu(NexusKits plugin, String kitId) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("edit-kit")), kitId);
    }

    private KitEditMenu(NexusKits plugin, MenuTemplate template, String kitId) {
        super(plugin, template.title(Placeholders.of("kit", kitId)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.kitId = kitId;
        permission(KitEditorMenu.PERMISSION);
        template.configure(this);
    }

    public String kitId() {
        return kitId;
    }

    @Override
    protected void render() {
        Kit kit = plugin.catalog().get(kitId);
        if (kit == null) {
            return;
        }
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("edit-items", click -> withKit(click, k -> KitItemsEditor.open(plugin, click.player(), k, this)));
        actions.put("rename", click -> prompt(click, "prompt.name", text -> {
            plugin.catalog().set(kitId, "name", text);
            return true;
        }));
        actions.put("set-description", click -> prompt(click, "prompt.description", text -> {
            List<String> lines = new ArrayList<>();
            if (!text.equalsIgnoreCase(clearWord())) {
                for (String line : text.split("\\|")) {
                    lines.add("<gray>" + line.strip());
                }
            }
            plugin.catalog().set(kitId, "description", lines);
            return true;
        }));
        actions.put("change-icon", click -> withKit(click, k -> IconPickerMenu.create(plugin, plugin.menus().getSection("icon-picker"),
                        k.icon(), Placeholders.of("kit", kitId), (p, material) -> {
                            plugin.catalog().set(kitId, "icon", material.name());
                            changed(p);
                            open(p);
                        })
                .parent(this).open(click.player())));
        actions.put("set-cooldown", click -> prompt(click, "prompt.cooldown", text -> {
            long seconds = text.equals("0") || text.equalsIgnoreCase(clearWord()) ? 0 : TimeFormatter.parseSeconds(text);
            if (seconds < 0) {
                plugin.messages().send(click.player(), "admin.bad-time", Placeholders.of("value", text));
                return false;
            }
            plugin.catalog().set(kitId, "cooldown-seconds", seconds);
            return true;
        }));
        actions.put("set-cost", click -> prompt(click, "prompt.cost", text -> {
            double cost;
            try {
                cost = text.equalsIgnoreCase("free") || text.equalsIgnoreCase(clearWord()) ? 0 : Double.parseDouble(text.strip());
            } catch (NumberFormatException e) {
                cost = -1;
            }
            if (cost < 0 || Double.isNaN(cost) || Double.isInfinite(cost)) {
                plugin.messages().send(click.player(), "editor.bad-number", Placeholders.of("value", text));
                return false;
            }
            plugin.catalog().set(kitId, "cost", cost);
            return true;
        }));
        actions.put("set-permission", click -> prompt(click, "prompt.permission", text -> {
            String value = text.strip();
            if (value.equalsIgnoreCase("none") || value.equalsIgnoreCase(clearWord())) {
                value = "";
            } else if (value.equalsIgnoreCase("default")) {
                value = "nexuskits.kit." + kitId;
            } else if (!value.matches("[A-Za-z0-9_.*-]{1,100}")) {
                plugin.messages().send(click.player(), "editor.bad-permission", Placeholders.of("value", text));
                return false;
            }
            plugin.catalog().set(kitId, "permission", value);
            return true;
        }));
        actions.put("toggle-one-time", click -> withKit(click, k -> {
            plugin.catalog().set(kitId, "one-time", !k.oneTime());
            changed(click.player());
            refresh();
        }));
        actions.put("toggle-first-join", click -> withKit(click, k -> {
            plugin.catalog().set(kitId, "first-join", !k.firstJoin());
            changed(click.player());
            refresh();
        }));
        actions.put("set-available-from", click -> prompt(click, "prompt.available-from", text -> date(click.player(), "available-from", text, false)));
        actions.put("set-available-until", click -> prompt(click, "prompt.available-until", text -> date(click.player(), "available-until", text, true)));
        actions.put("preview", click -> withKit(click, k -> new KitPreviewMenu(plugin, click.player(), k).parent(this).open(click.player())));
        actions.put("delete", this::delete);
        template.apply(this, plugin.kits().placeholders(kit), actions);
        for (int slot : template.slots('i')) {
            var item = itemAt(slot);
            if (item != null && item.item() != null) {
                set(slot, ItemBuilder.from(ItemBuilder.retype(item.item(), kit.icon()))
                        .addLore(kit.description(), plugin.kits().placeholders(kit)).build(), item.action());
            }
        }
    }

    private boolean date(Player player, String key, String text, boolean end) {
        if (text.equalsIgnoreCase("none") || text.equalsIgnoreCase(clearWord())) {
            plugin.catalog().set(kitId, key, null);
            return true;
        }
        long millis = plugin.catalog().parseTime(text, end);
        if (millis < 0) {
            plugin.messages().send(player, "editor.bad-date", Placeholders.of("value", text));
            return false;
        }
        plugin.catalog().set(kitId, key, text.strip());
        return true;
    }

    private String clearWord() {
        return plugin.messages().file().getString("editor.clear-word", "clear");
    }

    private void changed(Player player) {
        Kit kit = plugin.catalog().get(kitId);
        if (kit != null) {
            plugin.messages().send(player, "editor.saved", plugin.kits().placeholders(kit));
        }
    }

    /** Runs the action when the kit still exists; otherwise says so and goes back. */
    private void withKit(MenuClick click, Consumer<Kit> action) {
        Kit kit = plugin.catalog().get(kitId);
        if (kit == null) {
            plugin.messages().send(click.player(), "error.unknown-kit", Placeholders.of("kit", kitId));
            back(click.player());
            return;
        }
        action.accept(kit);
    }

    /** Closes the menu, asks in chat, applies the answer (true = saved) and reopens. */
    private void prompt(MenuClick click, String key, java.util.function.Predicate<String> apply) {
        withKit(click, kit -> {
            Player player = click.player();
            player.closeInventory();
            plugin.nexus().chatInput().request(player, plugin.promptText(key, player).replace("<kit>", kitId))
                    .thenAccept(input -> {
                        if (!player.isOnline()) {
                            return;
                        }
                        if (input.isPresent() && plugin.catalog().get(kitId) != null && apply.test(input.get())) {
                            changed(player);
                        }
                        if (plugin.catalog().get(kitId) != null) {
                            open(player);
                        }
                    });
        });
    }

    private void delete(MenuClick click) {
        withKit(click, kit -> ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("editor.confirm-delete", "Delete the kit <kit>?"))
                .placeholders(Placeholders.of("kit", kitId))
                .parent(this)
                .onConfirm(p -> {
                    if (plugin.catalog().delete(kitId)) {
                        plugin.messages().send(p, "admin.deleted", Placeholders.of("kit", kitId));
                    }
                    Menu parent = parent();
                    if (parent != null) {
                        parent.open(p);
                    } else {
                        p.closeInventory();
                    }
                })
                .open(click.player()));
    }
}
