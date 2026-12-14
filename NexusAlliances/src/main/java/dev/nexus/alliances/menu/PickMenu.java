package dev.nexus.alliances.menu;

import dev.nexus.alliances.NexusAlliances;
import dev.nexus.alliances.Org;
import dev.nexus.alliances.Relation;
import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Every other guild and town, to start something new with. */
public final class PickMenu extends PaginatedMenu {

    private final NexusAlliances plugin;
    private final Org me;
    private final MenuTemplate template;

    public PickMenu(NexusAlliances plugin, Org me) {
        this(plugin, me, MenuTemplate.from(plugin.menus().getSection("pick")));
    }

    private PickMenu(NexusAlliances plugin, Org me, MenuTemplate template) {
        super(plugin, template.title(Placeholders.create()), template.rows());
        this.plugin = plugin;
        this.me = me;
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
        List<Org> all = new ArrayList<>(plugin.service().allOrgs());
        all.sort(Comparator.comparing((Org o) -> o.name().toLowerCase(Locale.ROOT)));
        for (Org o : all) {
            if (o.key().equals(me.key())) {
                continue;
            }
            Relation r = plugin.service().relation(me, o);
            Placeholders ph = Placeholders.create().add("other", o.name()).add("kind", o.kind()).add("state", r.name().toLowerCase(Locale.ROOT));
            var item = ItemBuilder.of(o.kind().equals("town") ? Material.BELL : Material.WHITE_BANNER)
                    .name(template.text("entry-item.name", "<white><other>"), ph).lore(template.lines("entry-item.lore"), ph);
            out.add(MenuItem.of(item.build(), click -> new RelationMenu(plugin, me, o).parent(this).open(click.player())));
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
