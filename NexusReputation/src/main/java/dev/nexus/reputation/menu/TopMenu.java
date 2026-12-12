package dev.nexus.reputation.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.reputation.NexusReputation;
import dev.nexus.reputation.RepStore;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The 50 best reputations. */
public final class TopMenu extends PaginatedMenu {

    private final NexusReputation plugin;
    private final MenuTemplate template;
    private volatile List<RepStore.Top> loaded = List.of();
    private volatile boolean isLoaded;

    public TopMenu(NexusReputation plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("top")));
    }

    private TopMenu(NexusReputation plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        plugin.service().store().top(50).thenAccept(list -> {
            loaded = list;
            isLoaded = true;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                    refresh();
                }
            });
        });
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        List<MenuItem> out = new ArrayList<>();
        int rank = 1;
        for (RepStore.Top t : loaded) {
            String name = plugin.getServer().getOfflinePlayer(t.player()).getName();
            Placeholders ph = Placeholders.create().add("player", name == null ? t.player().toString().substring(0, 8) : name).add("score", String.valueOf(t.score()))
                    .add("level", plugin.service().level(t.score())).add("rank", String.valueOf(rank++));
            out.add(MenuItem.display(ItemBuilder.of(Material.PLAYER_HEAD).name(template.text("entry-item.name", "<white>#<rank> <player>"), ph)
                    .lore(template.lines("entry-item.lore"), ph).build()));
        }
        if (out.isEmpty() && isLoaded) {
            out.add(MenuItem.display(template.item("empty-item", null)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, null, Map.of());
    }
}
