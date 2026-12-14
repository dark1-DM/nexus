package dev.nexus.mentors.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.mentors.MentorService;
import dev.nexus.mentors.MentorStore;
import dev.nexus.mentors.NexusMentors;
import org.bukkit.entity.Player;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** New players waiting for a mentor. A click takes one on. */
public final class QueueMenu extends PaginatedMenu {

    private final NexusMentors plugin;
    private final MenuTemplate template;
    private volatile List<MentorStore.Request> loaded = List.of();
    private volatile boolean isLoaded;

    public QueueMenu(NexusMentors plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("queue")));
    }

    private QueueMenu(NexusMentors plugin, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected void onOpen(Player player) {
        long notBefore = System.currentTimeMillis() - plugin.service().settings().requestExpireHours() * 3_600_000L;
        plugin.service().store().queue(notBefore).thenAccept(list -> {
            loaded = list;
            isLoaded = true;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                var top = player.getOpenInventory().getTopInventory();
                if (player.isOnline() && top != null && top.getHolder(false) == this) {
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
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        for (MentorStore.Request r : loaded) {
            boolean online = plugin.getServer().getPlayer(r.mentee()) != null;
            Placeholders ph = Placeholders.of("player", r.name(), "date", fmt.format(new java.util.Date(r.createdAt())), "status", online ? "online" : "offline");
            out.add(MenuItem.of(template.item("entry-item", ph), click -> {
                Player p = click.player();
                plugin.service().accept(p, r.mentee()).thenAccept(res -> plugin.getServer().getScheduler().runTask(plugin, () -> {
                    plugin.messages().send(p, "result." + MentorService.name(res), Placeholders.of("player", r.name()));
                    if (p.isOnline()) {
                        new QueueMenu(plugin).open(p);
                    }
                }));
            }));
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
