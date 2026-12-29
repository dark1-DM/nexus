package dev.nexus.origins.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.IconPickerMenu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.origins.NexusOrigins;
import dev.nexus.origins.Origin;
import dev.nexus.origins.OriginEditor;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Admin: edits one origin. Buttons: name, icon, permission, impact, max level (chat), on/off, add attribute, delete
 * (confirmed). Content: its attributes (left-click: new value, shift-right: remove) and abilities (left-click:
 * cooldown, right-click: unlock level). Changes are saved to origins.yml and applied to online players at once.
 */
public final class OriginEditMenu extends PaginatedMenu {

    private final NexusOrigins plugin;
    private final MenuTemplate template;
    private final String originId;

    public OriginEditMenu(NexusOrigins plugin, String originId) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("origin-editor")), originId);
    }

    private OriginEditMenu(NexusOrigins plugin, MenuTemplate template, String originId) {
        super(plugin, template.title(Placeholders.create().parsed("origin",
                plugin.originsFile().getString("origins." + originId + ".name", originId))), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.originId = originId;
        template.configure(this);
        permission(OriginEditor.PERMISSION);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        OriginEditor ed = plugin.editor();
        for (String attr : ed.attributes(originId)) {
            Placeholders ph = Placeholders.create().add("attribute", attr).add("value", String.valueOf(ed.attributeValue(originId, attr)));
            out.add(MenuItem.of(template.item("attribute-item", ph), MenuItem.clicks(c -> editAttribute(c, attr), ClickType.SHIFT_RIGHT)));
        }
        String base = "origins." + originId + ".abilities.";
        for (String ab : ed.abilities(originId)) {
            Placeholders ph = Placeholders.create().parsed("ability", plugin.originsFile().getString(base + ab + ".name", ab))
                    .add("type", plugin.originsFile().getString(base + ab + ".type", "?"))
                    .add("cooldown", plugin.originsFile().getInt(base + ab + ".cooldown", 30))
                    .add("unlock_level", plugin.originsFile().getInt(base + ab + ".unlock-level", 1));
            out.add(MenuItem.of(template.item("ability-item", ph), MenuItem.clicks(c -> {
                String key = c.isRight() ? "unlock-level" : "cooldown";
                EditorMenu.askValue(plugin, c.player(), "editor.prompt-" + key, this, t -> {
                    try {
                        return ed.setAbilityNumber(originId, ab, key, Integer.parseInt(t.trim()));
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
                        plugin.messages().send(p, plugin.editor().removeAttribute(originId, attr) ? "editor.saved" : "editor.bad-value");
                        open(p);
                    }).onCancel(this::open).open(c.player());
            return;
        }
        EditorMenu.askValue(plugin, c.player(), "editor.prompt-attribute-value", this,
                t -> plugin.editor().setAttribute(originId, attr + " " + t.trim()));
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        OriginEditor ed = plugin.editor();
        if (!ed.exists(originId)) {
            return;
        }
        var file = plugin.originsFile();
        String base = "origins." + originId;
        var msgs = plugin.messages().file();
        boolean on = ed.isEnabled(originId);
        Origin o = plugin.catalog().get(originId);
        Placeholders ph = Placeholders.create().parsed("origin", file.getString(base + ".name", originId)).add("origin_id", originId)
                .add("permission", file.getString(base + ".permission", "").isEmpty() ? "-" : file.getString(base + ".permission", ""))
                .parsed("impact", file.getString(base + ".impact", "-"))
                .add("max_level", o == null ? file.getInt(base + ".max-level", 0) : o.maxLevel())
                .parsed("state", msgs.getString(on ? "editor.state-on" : "editor.state-off", ""));
        Map<String, Consumer<MenuClick>> actions = Map.of(
                "rename", c -> EditorMenu.askValue(plugin, c.player(), "editor.prompt-name", this, t -> ed.setName(originId, t.trim())),
                "icon", c -> IconPickerMenu.create(plugin, null, o == null ? Material.PLAYER_HEAD : o.icon(), ph, (pl, m) -> {
                    plugin.messages().send(pl, ed.setIcon(originId, m) ? "editor.saved" : "editor.bad-value");
                    open(pl);
                }).parent(this).open(c.player()),
                "permission", c -> EditorMenu.askValue(plugin, c.player(), "editor.prompt-permission", this,
                        t -> ed.setPermission(originId, t.trim())),
                "impact", c -> EditorMenu.askValue(plugin, c.player(), "editor.prompt-impact", this, t -> ed.setImpact(originId, t.trim())),
                "max-level", c -> EditorMenu.askValue(plugin, c.player(), "editor.prompt-max-level", this, t -> {
                    try {
                        return ed.setMaxLevel(originId, Integer.parseInt(t.trim()));
                    } catch (NumberFormatException e) {
                        return false;
                    }
                }),
                "toggle", c -> {
                    ed.setEnabled(originId, !ed.isEnabled(originId));
                    refresh();
                },
                "add-attribute", c -> EditorMenu.askValue(plugin, c.player(), "editor.prompt-attribute", this,
                        t -> ed.setAttribute(originId, t)),
                "delete", c -> ConfirmMenu.builder(plugin).question(msgs.getString("editor.delete-question", "Delete <origin>?"))
                        .placeholders(Placeholders.create().parsed("origin", file.getString(base + ".name", originId)))
                        .onConfirm(pl -> {
                            if (ed.delete(originId)) {
                                plugin.messages().send(pl, "editor.deleted", Placeholders.of("origin", originId));
                            }
                            new EditorMenu(plugin, pl).open(pl);
                        }).onCancel(this::open).open(c.player()));
        template.apply(this, ph, actions);
    }
}
