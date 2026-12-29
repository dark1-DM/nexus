package dev.nexus.events.menu;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.events.EventDef;
import dev.nexus.events.NexusEvents;
import dev.nexus.events.command.EventCommands;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Every competition, running ones first. Click opens its leaderboard. */
public final class EventsMenu extends PaginatedMenu {

    private final NexusEvents plugin;
    private final MenuTemplate template;

    public EventsMenu(NexusEvents plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("events")));
    }

    private EventsMenu(NexusEvents plugin, MenuTemplate template) {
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
        List<EventDef> defs = new ArrayList<>(plugin.service().defs());
        defs.sort((a, b) -> Boolean.compare(plugin.service().running(b.id()) != null, plugin.service().running(a.id()) != null));
        Player viewer = viewer();
        for (EventDef d : defs) {
            var l = plugin.service().running(d.id());
            Placeholders ph = Placeholders.create().add("event", d.name()).add("id", d.id()).add("type", (d.arena() == null ? d.type().name() : d.arena().kind().name()).toLowerCase().replace('_', ' '))
                    .add("left", l == null ? "" : EventCommands.minutes(l.endsAt - System.currentTimeMillis())).add("players", l == null ? "0" : String.valueOf(l.participants()))
                    .add("score", l == null || viewer == null ? "0" : String.valueOf(l.scoreOf(viewer.getUniqueId())))
                    .add("total", l == null ? "0" : String.valueOf(l.total())).add("target", String.valueOf(d.target()));
            String running = d.community() ? "goal-item" : "running-item";
            var item = ItemBuilder.of(d.icon()).name(template.text(l != null ? running + ".name" : "idle-item.name", "<white><event>"), ph)
                    .lore(template.lines(l != null ? running + ".lore" : "idle-item.lore"), ph);
            if (l != null) {
                item.glow(true);
            }
            out.add(MenuItem.of(item.build(), click -> new BoardMenu(plugin, d.id()).parent(this).open(click.player())));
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
