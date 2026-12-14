package dev.nexus.mines.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.mines.Mine;
import dev.nexus.mines.NexusMines;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The mines of the server. Clicking one teleports you there. */
public final class MineListMenu extends PaginatedMenu {

    private final NexusMines plugin;
    private final MenuTemplate template;

    public MineListMenu(NexusMines plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("list")));
    }

    private MineListMenu(NexusMines plugin, MenuTemplate template) {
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
        List<MenuItem> out = new ArrayList<>();
        for (Mine m : plugin.service().mines().values()) {
            Placeholders ph = Placeholders.create().add("id", m.id).add("world", m.world).add("table", m.table).add("percent", Math.round(m.minedFraction() * 100))
                    .add("eta", plugin.service().eta(m)).add("size", m.volume());
            var stack = ItemBuilder.retype(template.item("mine-item", ph), Material.IRON_PICKAXE);
            out.add(MenuItem.of(stack, c -> {
                Player p = c.player();
                if (m.resetting) {
                    plugin.messages().send(p, "tp.resetting");
                    return;
                }
                var to = m.exit() != null ? m.exit() : m.center();
                if (to == null) {
                    return;
                }
                p.closeInventory();
                plugin.nexus().teleports().teleport(p, to, "mine");
            }));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of());
    }
}
