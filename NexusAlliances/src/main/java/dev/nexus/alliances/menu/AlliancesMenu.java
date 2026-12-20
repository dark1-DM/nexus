package dev.nexus.alliances.menu;

import dev.nexus.alliances.AllianceStore;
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
import java.util.List;
import java.util.Map;

/** Everything an organisation has with others: allies, wars, truces and open requests. Click one to act on it. */
public final class AlliancesMenu extends PaginatedMenu {

    private final NexusAlliances plugin;
    private final Org me;
    private final MenuTemplate template;

    public AlliancesMenu(NexusAlliances plugin, Org me) {
        this(plugin, me, MenuTemplate.from(plugin.menus().getSection("main")));
    }

    private AlliancesMenu(NexusAlliances plugin, Org me, MenuTemplate template) {
        super(plugin, template.title(Placeholders.of("org", me.name())), template.rows());
        this.plugin = plugin;
        this.me = me;
        this.template = template;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    private MenuItem entry(String section, Material icon, Org other, String extra) {
        Placeholders ph = Placeholders.create().add("other", other.name()).add("kind", other.kind()).add("extra", extra);
        var item = ItemBuilder.of(icon).name(template.text(section + ".name", "<white><other>"), ph).lore(template.lines(section + ".lore"), ph);
        return MenuItem.of(item.build(), click -> new RelationMenu(plugin, me, other).parent(this).open(click.player()));
    }

    @Override
    protected List<MenuItem> entries() {
        var svc = plugin.service();
        List<MenuItem> out = new ArrayList<>();
        for (AllianceStore.Request r : svc.incoming(me)) {
            Org o = svc.resolve(r.from());
            if (o != null) {
                out.add(entry(r.type().equals("TRUCE") ? "truce-offer-item" : "request-item", Material.WRITABLE_BOOK, o, ""));
            }
        }
        for (Org o : svc.related(me, Relation.ALLIED)) {
            out.add(entry("ally-item", Material.LIME_BANNER, o, ""));
        }
        for (Org o : svc.related(me, Relation.WAR)) {
            out.add(entry("war-item", Material.RED_BANNER, o, ""));
        }
        for (Org o : svc.related(me, Relation.TRUCE)) {
            long left = Math.max(0, svc.relationUntil(me, o) - System.currentTimeMillis()) / 60_000L;
            out.add(entry("truce-item", Material.WHITE_BANNER, o, left + " min"));
        }
        for (AllianceStore.Request r : svc.outgoing(me)) {
            Org o = svc.resolve(r.to());
            if (o != null) {
                out.add(entry("sent-item", Material.PAPER, o, ""));
            }
        }
        if (out.isEmpty()) {
            out.add(MenuItem.display(template.item("empty-item", null)));
        }
        return out;
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("org", me.name()), Map.of(
                "new", click -> new PickMenu(plugin, me).parent(this).open(click.player())));
    }
}
