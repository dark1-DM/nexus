package dev.nexus.events.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.events.EventStore;
import dev.nexus.events.NexusEvents;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Leaderboard of a running event, or of its last finished run. */
public final class BoardMenu extends PaginatedMenu {

    private final NexusEvents plugin;
    private final MenuTemplate template;
    private final String eventId;
    private volatile List<EventStore.Score> loaded = List.of();
    private volatile boolean isLoaded;

    public BoardMenu(NexusEvents plugin, String eventId) {
        this(plugin, eventId, MenuTemplate.from(plugin.menus().getSection("board")));
    }

    private BoardMenu(NexusEvents plugin, String eventId, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create().add("event", plugin.service().def(eventId) == null ? eventId : plugin.service().def(eventId).name())), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.eventId = eventId;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        var live = plugin.service().running(eventId);
        if (live != null) {
            loaded = plugin.service().standings(live, 200);
            isLoaded = true;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (player.isOnline() && player.getOpenInventory().getTopInventory().getHolder(false) == this) {
                    refresh();
                }
            });
            return;
        }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                var last = plugin.service().store().lastEnded(eventId);
                loaded = last.isPresent() ? plugin.service().store().top(last.get().id(), 200) : List.of();
            } catch (java.sql.SQLException e) {
                loaded = List.of();
            }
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
        for (EventStore.Score s : loaded) {
            Placeholders ph = Placeholders.create().add("player", s.name()).add("score", String.valueOf(s.score())).add("position", String.valueOf(rank++));
            out.add(MenuItem.display(ItemBuilder.of(Material.PLAYER_HEAD).name(template.text("entry-item.name", "<white>#<position> <player>"), ph)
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
