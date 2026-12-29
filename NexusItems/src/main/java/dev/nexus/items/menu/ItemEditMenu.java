package dev.nexus.items.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.message.Placeholders;
import dev.nexus.items.CustomItem;
import dev.nexus.items.ItemCategory;
import dev.nexus.items.ItemEditor;
import dev.nexus.items.NexusItems;
import dev.nexus.items.Rarity;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.IconPickerMenu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Admin: edits one item. Buttons: name, material, rarity and category (click cycles), lore (left: add a line,
 * right: clear), model, glow, unbreakable, placeable, permission, min level, add attribute, on/off, get one, delete.
 * Content: attributes (left: new value, shift-right: remove) and abilities (left: cooldown, right: chance).
 */
public final class ItemEditMenu extends PaginatedMenu {

    private final NexusItems plugin;
    private final MenuTemplate template;
    private final String itemId;

    public ItemEditMenu(NexusItems plugin, String itemId) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("item-editor")), itemId);
    }

    private ItemEditMenu(NexusItems plugin, MenuTemplate template, String itemId) {
        super(plugin, template.title(Placeholders.create().parsed("item", plugin.editor().get(itemId, "name", itemId))), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.itemId = itemId;
        template.configure(this);
        permission(ItemEditor.PERMISSION);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        ItemEditor ed = plugin.editor();
        for (String attr : ed.attributes(itemId)) {
            Placeholders ph = Placeholders.create().add("attribute", attr).add("value", String.valueOf(ed.attributeValue(itemId, attr)));
            out.add(MenuItem.of(template.item("attribute-entry", ph), MenuItem.clicks(c -> editAttribute(c, attr), ClickType.SHIFT_RIGHT)));
        }
        String base = "abilities.";
        for (String ab : ed.abilities(itemId)) {
            Placeholders ph = Placeholders.create().parsed("ability", ed.get(itemId, base + ab + ".name", ab))
                    .add("type", ed.get(itemId, base + ab + ".type", "?")).add("trigger", ed.get(itemId, base + ab + ".trigger", "RIGHT_CLICK"))
                    .add("cooldown", ed.get(itemId, base + ab + ".cooldown", "0")).add("chance", ed.get(itemId, base + ab + ".chance", "100"));
            out.add(MenuItem.of(template.item("ability-entry", ph), MenuItem.clicks(c -> {
                String key = c.isRight() ? "chance" : "cooldown";
                ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-" + key, this, t -> {
                    try {
                        return ed.setAbilityNumber(itemId, ab, key, Double.parseDouble(t.trim()));
                    } catch (NumberFormatException e) {
                        return false;
                    }
                });
            }, ClickType.RIGHT)));
        }
        return out;
    }

    private void editAttribute(MenuClick c, String attr) {
        if (c.isShift() && c.isRight()) {
            ConfirmMenu.builder(plugin).question(plugin.messages().file().getString("editor.attribute-delete-question", "Remove?"))
                    .placeholders(Placeholders.of("attribute", attr))
                    .onConfirm(p -> {
                        plugin.messages().send(p, plugin.editor().removeAttribute(itemId, attr) ? "editor.saved" : "editor.bad-value");
                        open(p);
                    }).onCancel(this::open).open(c.player());
            return;
        }
        ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-attribute-value", this,
                t -> plugin.editor().setAttribute(itemId, attr + " " + t.trim()));
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    private static <T> T next(List<T> list, T current) {
        int i = list.indexOf(current);
        return list.get((i + 1) % list.size());
    }

    @Override
    protected void renderFrame() {
        ItemEditor ed = plugin.editor();
        if (!ed.exists(itemId)) {
            return;
        }
        var msgs = plugin.messages().file();
        CustomItem item = plugin.catalog().get(itemId);
        Rarity rarity = plugin.catalog().rarity(ed.get(itemId, "rarity", ""));
        ItemCategory category = plugin.catalog().category(ed.get(itemId, "category", "misc"));
        String model = ed.get(itemId, "item-model", ed.get(itemId, "custom-model-data", "-"));
        Placeholders ph = Placeholders.create().parsed("item", ed.get(itemId, "name", itemId)).add("item_id", itemId)
                .add("material", ed.get(itemId, "material", "?"))
                .parsed("rarity", rarity == null ? "?" : rarity.name()).parsed("category", category == null ? "?" : category.name())
                .add("lore_lines", ed.lore(itemId).size()).add("model", model)
                .add("permission", ed.get(itemId, "restrictions.permission", "").isEmpty() ? "-" : ed.get(itemId, "restrictions.permission", ""))
                .add("min_level", ed.get(itemId, "restrictions.min-level", "0"))
                .parsed("glow", msgs.getString(ed.flag(itemId, "glow") ? "editor.yes" : "editor.no", ""))
                .parsed("unbreakable", msgs.getString(ed.flag(itemId, "unbreakable") ? "editor.yes" : "editor.no", ""))
                .parsed("placeable", msgs.getString(ed.flag(itemId, "placeable") ? "editor.yes" : "editor.no", ""))
                .parsed("state", msgs.getString(ed.isEnabled(itemId) ? "editor.state-on" : "editor.state-off", ""));
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("rename", c -> ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-name", this,
                t -> ed.setName(itemId, t.trim())));
        actions.put("material", c -> IconPickerMenu.create(plugin, null, item == null ? Material.PAPER : item.material(), ph, (pl, m) -> {
            plugin.messages().send(pl, ed.setMaterial(itemId, m) ? "editor.saved" : "editor.bad-value");
            open(pl);
        }).parent(this).open(c.player()));
        actions.put("rarity", c -> {
            List<String> ids = plugin.catalog().rarities().stream().map(Rarity::id).toList();
            ed.setRarity(itemId, next(ids, rarity == null ? ids.getFirst() : rarity.id()));
            refresh();
        });
        actions.put("category", c -> {
            List<String> ids = plugin.catalog().categories().stream().map(ItemCategory::id).toList();
            ed.setCategory(itemId, next(ids, category == null ? ids.getFirst() : category.id()));
            refresh();
        });
        actions.put("lore", MenuItem.clicks(c -> {
            if (c.isRight()) {
                ed.clearLore(itemId);
                refresh();
                return;
            }
            ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-lore", this, t -> ed.addLore(itemId, t));
        }, ClickType.RIGHT));
        actions.put("model", c -> ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-model", this,
                t -> ed.setModel(itemId, t)));
        for (String flag : List.of("glow", "unbreakable", "placeable")) {
            actions.put(flag, c -> {
                ed.toggle(itemId, flag);
                refresh();
            });
        }
        actions.put("permission", c -> ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-permission", this,
                t -> ed.setPermission(itemId, t.trim())));
        actions.put("min-level", c -> ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-min-level", this, t -> {
            try {
                return ed.setMinLevel(itemId, Integer.parseInt(t.trim()));
            } catch (NumberFormatException e) {
                return false;
            }
        }));
        actions.put("add-attribute", c -> ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-attribute", this,
                t -> ed.setAttribute(itemId, t)));
        actions.put("toggle", c -> {
            ed.setEnabled(itemId, !ed.isEnabled(itemId));
            refresh();
        });
        actions.put("get", c -> {
            CustomItem now = plugin.catalog().get(itemId);
            if (now != null) {
                plugin.items().give(c.player(), plugin.factory().create(now, 1), 1);
            }
        });
        actions.put("delete", c -> ConfirmMenu.builder(plugin).question(msgs.getString("editor.delete-question", "Delete <item>?"))
                .placeholders(Placeholders.create().parsed("item", ed.get(itemId, "name", itemId)))
                .onConfirm(pl -> {
                    if (ed.delete(itemId)) {
                        plugin.messages().send(pl, "editor.deleted", Placeholders.of("item", itemId));
                    }
                    new EditorMenu(plugin, pl).open(pl);
                }).onCancel(this::open).open(c.player()));
        template.apply(this, ph, actions);
    }
}
