package dev.nexus.leaderboards.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.leaderboards.Entry;
import dev.nexus.leaderboards.Metric;
import dev.nexus.leaderboards.NexusLeaderboards;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import org.bukkit.entity.Player;

import java.util.List;
import java.util.Map;

/** The list of rankings; click one to see it. */
public final class BoardsMenu extends Menu {

    private final NexusLeaderboards plugin;
    private final MenuTemplate template;

    public BoardsMenu(NexusLeaderboards plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("boards")));
    }

    private BoardsMenu(NexusLeaderboards plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
        permission("nexusleaderboards.use");
    }

    @Override
    protected void render() {
        template.apply(this, null, Map.of());
        List<Integer> slots = template.slots('.');
        Player viewer = viewer();
        int i = 0;
        for (Metric m : plugin.boards().registry().all()) {
            if (!plugin.boards().enabled(m) || i >= slots.size()) {
                continue;
            }
            Entry leader = plugin.boards().at(m.id(), 1);
            int rank = viewer == null ? -1 : plugin.boards().rankOf(m.id(), viewer.getUniqueId());
            String empty = plugin.messages().file().getString("menu.empty", "-");
            Placeholders ph = Placeholders.of("name", plugin.boards().displayName(m))
                    .add("leader", leader == null ? empty : leader.name())
                    .add("leader_value", leader == null ? empty : plugin.boards().format(m, leader.value()))
                    .add("rank", rank < 0 ? empty : String.valueOf(rank));
            var item = ItemBuilder.of(plugin.boards().icon(m)).name(template.text("board-item.name", "<white><name>"), ph)
                    .lore(template.lines("board-item.lore"), ph).hideAttributes(true).build();
            set(slots.get(i++), item, c -> new BoardMenu(plugin, m).parent(this).open(c.player()));
        }
    }
}
