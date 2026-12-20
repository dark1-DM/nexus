package dev.nexus.mentors.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.mentors.MentorService;
import dev.nexus.mentors.MentorStore;
import dev.nexus.mentors.NexusMentors;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** The mentors who are online and take new players. A click puts you in the queue. */
public final class BrowserMenu extends PaginatedMenu {

    private final NexusMentors plugin;
    private final MenuTemplate template;

    public BrowserMenu(NexusMentors plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("browser")));
    }

    private BrowserMenu(NexusMentors plugin, MenuTemplate template) {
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
        MentorService s = plugin.service();
        List<MenuItem> out = new ArrayList<>();
        for (Player online : plugin.getServer().getOnlinePlayers()) {
            MentorStore.Profile pr = s.profile(online.getUniqueId()).orElse(null);
            if (pr == null || !pr.state().equals("ACTIVE") || !pr.accepting()) {
                continue;
            }
            int n = s.pairsOfMentor(online.getUniqueId()).size();
            Placeholders ph = Placeholders.of("player", online.getName(), "count", n, "max", s.settings().maxMentees());
            out.add(MenuItem.of(template.item(n >= s.settings().maxMentees() ? "full-item" : "entry-item", ph), click -> {
                Player p = click.player();
                s.request(p).thenAccept(r -> plugin.getServer().getScheduler().runTask(plugin, () -> plugin.messages().send(p, "result." + MentorService.name(r))));
                p.closeInventory();
            }));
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
