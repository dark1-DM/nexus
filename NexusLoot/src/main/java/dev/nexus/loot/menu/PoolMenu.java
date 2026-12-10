package dev.nexus.loot.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.loot.LootService;
import dev.nexus.loot.NexusLoot;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The items of a shared pool. Click an item to take it. */
public final class PoolMenu extends PaginatedMenu {

    private final LootService loot;
    private final PoolSession session;
    private final MenuTemplate template;

    public PoolMenu(Plugin plugin, LootService loot, PoolSession session) {
        this(plugin, loot, session, MenuTemplate.from(((NexusLoot) plugin).menus().getSection("pool")));
    }

    private PoolMenu(Plugin plugin, LootService loot, PoolSession session, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.loot = loot;
        this.session = session;
        this.template = template;
        template.configure(this);
    }

    public PoolSession session() {
        return session;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        for (int i = 0; i < session.pool().size(); i++) {
            ItemStack item = session.pool().peek(i);
            if (item == null) {
                // keep the slot: items must not shift under a player who is about to click
                out.add(MenuItem.display(template.item("taken-item", null)));
                continue;
            }
            int index = i;
            out.add(MenuItem.of(item, click -> {
                if (!session.take(click.player(), index)) {
                    loot.nexus().sounds().play(click.player(), "error");
                }
                refresh();
            }));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
