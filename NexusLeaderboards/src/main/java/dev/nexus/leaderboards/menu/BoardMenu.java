package dev.nexus.leaderboards.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.leaderboards.Entry;
import dev.nexus.leaderboards.Metric;
import dev.nexus.leaderboards.NexusLeaderboards;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** One ranking, best first. Ranking data comes from the snapshot, so opening the menu costs no query. */
public final class BoardMenu extends PaginatedMenu {

    private final NexusLeaderboards plugin;
    private final MenuTemplate template;
    private final Metric metric;

    public BoardMenu(NexusLeaderboards plugin, Metric metric) {
        this(plugin, metric, MenuTemplate.from(plugin.menus().getSection("board")));
    }

    private BoardMenu(NexusLeaderboards plugin, Metric metric, MenuTemplate template) {
        super(plugin, template.title(Placeholders.of("name", plugin.boards().displayName(metric))), template.rows());
        this.plugin = plugin;
        this.metric = metric;
        this.template = template;
        template.configure(this);
        permission("nexusleaderboards.use");
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        int rank = 1;
        for (Entry e : plugin.boards().top(metric.id())) {
            Placeholders ph = Placeholders.of("rank", String.valueOf(rank++)).add("player", e.name())
                    .add("value", plugin.boards().format(metric, e.value()));
            ItemBuilder item = ItemBuilder.of(metric.id().equals("guildlevel") ? Material.WHITE_BANNER : Material.PLAYER_HEAD)
                    .name(template.text("entry-item.name", "<white>#<rank> <player>"), ph).lore(template.lines("entry-item.lore"), ph);
            if (!metric.id().equals("guildlevel")) {
                item.skullOwner(plugin.getServer().getOfflinePlayer(e.id()));
            }
            out.add(MenuItem.display(item.build()));
        }
        if (out.isEmpty()) {
            out.add(MenuItem.display(template.item("empty-item", null)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
