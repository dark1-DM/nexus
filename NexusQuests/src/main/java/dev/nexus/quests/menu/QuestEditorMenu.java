package dev.nexus.quests.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.item.ItemParser;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.ChatPrompt;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.quests.NexusQuests;
import dev.nexus.quests.Quest;
import dev.nexus.quests.QuestCategory;
import dev.nexus.quests.QuestEditor;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Admin: every quest in quests.yml (also turned-off ones) and a button to create one. */
public final class QuestEditorMenu extends PaginatedMenu {

    private final NexusQuests plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public QuestEditorMenu(NexusQuests plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("editor")), viewer);
    }

    private QuestEditorMenu(NexusQuests plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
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
        var msgs = plugin.messages().file();
        for (String id : ed.ids()) {
            Quest q = plugin.catalog().get(id);
            boolean on = ed.isEnabled(id);
            QuestCategory type = ed.type(id);
            Placeholders ph = Placeholders.create().parsed("quest_name", ed.get(id, "name", id)).add("quest", id)
                    .parsed("type", msgs.getString("categories." + type.id(), type.id()))
                    .add("objectives", ed.objectives(id).size())
                    .parsed("state", msgs.getString(on ? (q == null ? "editor.state-invalid" : "editor.state-on") : "editor.state-off", ""));
            Material icon = ItemParser.parseMaterial(ed.get(id, "icon", "BOOK"));
            out.add(MenuItem.of(ItemBuilder.retype(template.item("quest-entry", ph), q == null ? Material.BARRIER : icon == null ? Material.BOOK : icon),
                    c -> new QuestEditMenu(plugin, id).parent(this).open(viewer)));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of("new-quest", c -> ChatPrompt.ask(plugin, plugin.messages(), viewer,
                "editor.prompt-new-quest", this, text -> {
                    String[] parts = text.trim().toLowerCase(Locale.ROOT).split("\\s+");
                    QuestCategory type = parts.length > 1 ? QuestCategory.parse(parts[1]) : QuestCategory.STORY;
                    if (plugin.editor().create(parts[0], type)) {
                        plugin.messages().send(viewer, "editor.created", Placeholders.of("quest", parts[0]));
                        new QuestEditMenu(plugin, parts[0]).parent(this).open(viewer);
                        return false;
                    }
                    plugin.messages().send(viewer, "editor.bad-value");
                    return true;
                })));
    }
}
