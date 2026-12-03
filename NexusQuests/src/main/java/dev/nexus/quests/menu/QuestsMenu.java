package dev.nexus.quests.menu;

import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.core.message.Placeholders;
import dev.nexus.quests.NexusQuests;
import dev.nexus.quests.QuestCategory;
import org.bukkit.entity.Player;

import java.util.Map;

/** Hub with buttons for daily, weekly, story, repeatable and permanent quests, and the quest level. */
public final class QuestsMenu extends Menu {

    private final NexusQuests plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public QuestsMenu(NexusQuests plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("quests")), viewer);
    }

    private QuestsMenu(NexusQuests plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(Placeholders.of("player", viewer.getName())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        template.configure(this);
    }

    @Override
    protected void render() {
        var d = plugin.quests().data(viewer.getUniqueId());
        Placeholders ph = Placeholders.create().add("player", viewer.getName())
                .add("level", d == null ? 1 : plugin.quests().level(d))
                .add("xp", d == null ? 0 : plugin.quests().xpInLevel(d))
                .add("xp_needed", d == null ? 0 : plugin.quests().xpFor(plugin.quests().level(d)))
                .add("completions", d == null ? 0 : d.totalCompletions())
                .add("claimable", plugin.quests().claimable(viewer))
                .add("daily_reset", plugin.nexus().time().formatMillis(plugin.quests().untilReset(QuestCategory.DAILY)))
                .add("weekly_reset", plugin.nexus().time().formatMillis(plugin.quests().untilReset(QuestCategory.WEEKLY)));
        for (QuestCategory c : QuestCategory.values()) {
            ph.add(c.id() + "_done", plugin.quests().completedCount(viewer, c))
                    .add(c.id() + "_total", plugin.quests().active(viewer, c).size());
        }
        template.apply(this, ph, Map.of(
                "daily", click -> open(click.player(), QuestCategory.DAILY),
                "weekly", click -> open(click.player(), QuestCategory.WEEKLY),
                "story", click -> open(click.player(), QuestCategory.STORY),
                "repeatable", click -> open(click.player(), QuestCategory.REPEATABLE),
                "permanent", click -> open(click.player(), QuestCategory.PERMANENT)));
    }

    private void open(Player p, QuestCategory c) {
        new QuestListMenu(plugin, p, c).parent(this).open(p);
    }
}
