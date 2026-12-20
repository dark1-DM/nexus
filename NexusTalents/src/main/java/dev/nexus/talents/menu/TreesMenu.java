package dev.nexus.talents.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.talents.NexusTalents;
import dev.nexus.talents.Tree;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** All trees with the points the player can spend on them. */
public final class TreesMenu extends PaginatedMenu {

    private final NexusTalents plugin;
    private final MenuTemplate template;

    public TreesMenu(NexusTalents plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("trees")));
    }

    private TreesMenu(NexusTalents plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        Player p = viewer();
        List<MenuItem> out = new ArrayList<>();
        var s = plugin.service();
        for (Tree t : s.trees()) {
            int owned = 0;
            int max = 0;
            for (Tree.Node n : t.nodes()) {
                owned += s.rank(p.getUniqueId(), t.id(), n.id());
                max += n.maxRank();
            }
            Placeholders ph = Placeholders.of("tree", t.name(), "points", s.points(p.getUniqueId(), t.pool()), "owned", owned).add("max", max).add("pool", t.pool());
            out.add(MenuItem.of(ItemBuilder.retype(template.item("tree-item", ph), t.icon()), click -> new TreeMenu(plugin, t, this).open(click.player())));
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
