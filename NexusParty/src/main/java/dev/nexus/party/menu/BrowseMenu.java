package dev.nexus.party.menu;

import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.party.NexusParty;
import dev.nexus.party.Party;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Open parties anybody may join. */
public final class BrowseMenu extends PaginatedMenu {

    private final NexusParty plugin;
    private final MenuTemplate template;

    public BrowseMenu(NexusParty plugin) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("browse")));
    }

    private BrowseMenu(NexusParty plugin, MenuTemplate template) {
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
        for (Party party : plugin.parties().parties()) {
            if (!party.open()) {
                continue;
            }
            Placeholders ph = Placeholders.create().add("party", party.name()).add("leader", party.leaderName())
                    .add("size", party.size()).add("max", plugin.parties().maxSize(party));
            out.add(MenuItem.of(template.item("party-item", ph), click -> {
                Player p = click.player();
                if (PartyMenus.report(plugin, p, plugin.parties().joinOpen(p, party.leaderName()))) {
                    p.closeInventory();
                    PartyMenus.openMain(plugin, p);
                } else {
                    refresh();
                }
            }));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.create()));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create(), Map.of());
    }
}
