package dev.nexus.quests.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.IconPickerMenu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.quests.NexusQuests;
import dev.nexus.quests.QuestCategory;
import dev.nexus.quests.QuestEditor;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Admin: edits one quest. Buttons: name, icon, type (cycles), weight, permission, quest level, quest XP, cooldown,
 * money reward, next quest, NPC, add objective, add visit-here objective, on/off, delete. Content: the objectives
 * (left: amount, shift-right: remove).
 */
public final class QuestEditMenu extends PaginatedMenu {

    private final NexusQuests plugin;
    private final MenuTemplate template;
    private final String questId;

    public QuestEditMenu(NexusQuests plugin, String questId) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("quest-editor")), questId);
    }

    private QuestEditMenu(NexusQuests plugin, MenuTemplate template, String questId) {
        super(plugin, template.title(Placeholders.create().parsed("quest_name", plugin.editor().get(questId, "name", questId))), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.questId = questId;
        template.configure(this);
        permission(QuestEditor.PERMISSION);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        QuestEditor ed = plugin.editor();
        List<Map<?, ?>> objectives = ed.objectives(questId);
        for (int i = 0; i < objectives.size(); i++) {
            Map<?, ?> o = objectives.get(i);
            Object targets = o.get("targets") != null ? o.get("targets") : o.get("target");
            Placeholders ph = Placeholders.create().add("index", i + 1).add("type", String.valueOf(o.get("type")))
                    .add("amount", String.valueOf(o.get("amount") == null ? 1 : o.get("amount")))
                    .add("targets", targets == null ? (o.get("location") != null ? String.valueOf(o.get("location")) : "*") : String.valueOf(targets));
            int index = i;
            out.add(MenuItem.of(template.item("objective-entry", ph), MenuItem.clicks(c -> editObjective(c, index), ClickType.SHIFT_RIGHT)));
        }
        return out;
    }

    private void editObjective(MenuClick c, int index) {
        if (c.isShift() && c.isRight()) {
            ConfirmMenu.builder(plugin).question(plugin.messages().file().getString("editor.objective-delete-question", "Remove it?"))
                    .placeholders(Placeholders.of("index", index + 1))
                    .onConfirm(p -> {
                        plugin.messages().send(p, plugin.editor().removeObjective(questId, index) ? "editor.saved" : "editor.bad-value");
                        open(p);
                    }).onCancel(this::open).open(c.player());
            return;
        }
        ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-amount", this, t -> {
            try {
                return plugin.editor().setObjectiveAmount(questId, index, Integer.parseInt(t.trim()));
            } catch (NumberFormatException e) {
                return false;
            }
        });
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    private Consumer<MenuClick> number(String key) {
        return c -> ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-" + key.replace("rewards.", ""), this, t -> {
            try {
                return plugin.editor().setNumber(questId, key, Long.parseLong(t.trim()));
            } catch (NumberFormatException e) {
                return false;
            }
        });
    }

    @Override
    protected void renderFrame() {
        QuestEditor ed = plugin.editor();
        if (!ed.exists(questId)) {
            return;
        }
        var msgs = plugin.messages().file();
        QuestCategory type = ed.type(questId);
        String npc = ed.get(questId, "npc", "");
        Placeholders ph = Placeholders.create().parsed("quest_name", ed.get(questId, "name", questId)).add("quest", questId)
                .parsed("type", msgs.getString("categories." + type.id(), type.id()))
                .add("weight", ed.get(questId, "weight", "1")).add("min_level", ed.get(questId, "min-level", "0"))
                .add("quest_xp", ed.get(questId, "quest-xp", "0")).add("cooldown", ed.get(questId, "cooldown", "0"))
                .add("money", ed.get(questId, "rewards.money", "0"))
                .add("permission", ed.get(questId, "permission", "").isEmpty() ? "-" : ed.get(questId, "permission", ""))
                .add("next", ed.get(questId, "next", "-")).add("npc", npc.isEmpty() ? "-" : npc)
                .parsed("state", msgs.getString(ed.isEnabled(questId) ? "editor.state-on" : "editor.state-off", ""));
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("rename", c -> ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-name", this,
                t -> ed.setName(questId, t.trim())));
        Material icon = ItemParser.parseMaterial(ed.get(questId, "icon", "BOOK"));
        actions.put("icon", c -> IconPickerMenu.create(plugin, null, icon == null ? Material.BOOK : icon, ph, (pl, m) -> {
            plugin.messages().send(pl, ed.setIcon(questId, m) ? "editor.saved" : "editor.bad-value");
            open(pl);
        }).parent(this).open(c.player()));
        actions.put("type", c -> {
            List<QuestCategory> all = Arrays.asList(QuestCategory.values());
            ed.setType(questId, all.get((all.indexOf(type) + 1) % all.size()));
            refresh();
        });
        actions.put("weight", number("weight"));
        actions.put("min-level", number("min-level"));
        actions.put("quest-xp", number("quest-xp"));
        actions.put("cooldown", number("cooldown"));
        actions.put("money", number("rewards.money"));
        actions.put("permission", c -> ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-permission", this,
                t -> ed.setPermission(questId, t.trim())));
        actions.put("next", c -> ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-next", this,
                t -> ed.setNext(questId, t)));
        actions.put("npc", c -> ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-npc", this,
                t -> ed.setNpc(questId, t)));
        actions.put("add-objective", c -> ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-objective", this,
                t -> ed.addObjective(questId, t)));
        actions.put("visit-here", c -> ChatPrompt.askValue(plugin, plugin.messages(), c.player(), "editor.prompt-radius", this, t -> {
            try {
                var l = c.player().getLocation();
                return ed.addVisit(questId, l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), Double.parseDouble(t.trim()));
            } catch (NumberFormatException e) {
                return false;
            }
        }));
        actions.put("toggle", c -> {
            ed.setEnabled(questId, !ed.isEnabled(questId));
            refresh();
        });
        actions.put("delete", c -> ConfirmMenu.builder(plugin).question(msgs.getString("editor.delete-question", "Delete <quest_name>?"))
                .placeholders(Placeholders.create().parsed("quest_name", ed.get(questId, "name", questId)))
                .onConfirm(pl -> {
                    if (ed.delete(questId)) {
                        plugin.messages().send(pl, "editor.deleted", Placeholders.of("quest", questId));
                    }
                    new QuestEditorMenu(plugin, pl).open(pl);
                }).onCancel(this::open).open(c.player()));
        template.apply(this, ph, actions);
    }
}
