package dev.nexus.auction.menu;

import dev.nexus.auction.AuctionService;
import dev.nexus.auction.Listing;
import dev.nexus.auction.NexusAuction;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Expired, cancelled and removed listings and bought items that didn't fit, waiting to be claimed. Plugin action: claim-all. */
public final class CollectionMenu extends PaginatedMenu {

    private final NexusAuction plugin;
    private final MenuTemplate template;
    private final Player viewer;

    public CollectionMenu(NexusAuction plugin, Player viewer) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("collection")), viewer);
    }

    private CollectionMenu(NexusAuction plugin, MenuTemplate template, Player viewer) {
        super(plugin, template.title(null), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        template.configure(this);
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        AuctionService auctions = plugin.auctions();
        List<MenuItem> out = new ArrayList<>();
        for (Listing l : auctions.returns(viewer.getUniqueId())) {
            Placeholders ph = auctions.placeholders(l).parsed("reason", plugin.messages().file()
                    .getString("reason." + l.status().name().toLowerCase(java.util.Locale.ROOT), l.status().name()));
            out.add(MenuItem.of(AuctionMenus.display(template, l, ph, "return-lines"),
                    click -> auctions.claim(click.player(), l.id()).thenAccept(r -> {
                        auctions.report(click.player(), r, l);
                        refresh();
                    })));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", null));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.of("count", plugin.auctions().returns(viewer.getUniqueId()).size()),
                Map.of("claim-all", click -> plugin.auctions().claimAll(click.player()).thenAccept(r -> {
                    plugin.messages().send(click.player(), r[1] == 0 ? "auction.claimed-all" : "auction.claimed-some",
                            Placeholders.of("count", r[0], "left", r[1]));
                    plugin.nexus().sounds().play(click.player(), r[0] > 0 ? "success" : "error");
                    refresh();
                })));
    }
}
