package dev.nexus.quests.menu;

import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import dev.nexus.quests.NexusQuests;
import dev.nexus.quests.PlayerQuests;
import dev.nexus.quests.Quest;
import dev.nexus.quests.QuestCategory;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Quests of one category with a progress bar per objective. Click a completed quest to claim its reward. */
public final class QuestListMenu extends PaginatedMenu {

    private final NexusQuests plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final QuestCategory category;

    public QuestListMenu(NexusQuests plugin, Player viewer, QuestCategory category) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("quest-list")), viewer, category);
    }

    private QuestListMenu(NexusQuests plugin, MenuTemplate template, Player viewer, QuestCategory category) {
        super(plugin, template.title(Placeholders.of("category",
                plugin.messages().file().getString("categories." + category.id(), category.id()))), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.category = category;
        template.configure(this);
    }

    public QuestCategory category() {
        return category;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        PlayerQuests d = plugin.quests().data(viewer.getUniqueId());
        if (d == null) {
            return out;
        }
        java.util.LinkedHashSet<Quest> shown = new java.util.LinkedHashSet<>(plugin.quests().active(viewer, category));
        shown.addAll(plugin.quests().available(viewer, category));
        if (plugin.settingsFile().getBoolean("menus.show-locked", true)) {
            shown.addAll(plugin.quests().locked(viewer, category));
        }
        List<Quest> order = plugin.catalog().of(category);
        List<Quest> sorted = new ArrayList<>(shown);
        sorted.sort(java.util.Comparator.comparingInt(order::indexOf));
        for (Quest q : sorted) {
            out.add(QuestEntries.item(plugin, template, viewer, d, q, false, this));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        Placeholders ph = Placeholders.create()
                .add("category", plugin.messages().file().getString("categories." + category.id(), category.id()))
                .add("reset", category != QuestCategory.DAILY && category != QuestCategory.WEEKLY
                        ? plugin.messages().file().getString("format.never", "never")
                        : plugin.nexus().time().formatMillis(plugin.quests().untilReset(category)))
                .add("done", plugin.quests().completedCount(viewer, category))
                .add("total", plugin.quests().active(viewer, category).size());
        template.apply(this, ph, Map.of());
    }
}
