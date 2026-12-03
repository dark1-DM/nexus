package dev.nexus.auction.menu;

import dev.nexus.auction.AuctionService;
import dev.nexus.auction.Listing;
import dev.nexus.auction.NexusAuction;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** A seller's active listings. Clicking one asks to cancel it (own listings, or any with nexusauction.admin.manage). */
public final class MyListingsMenu extends PaginatedMenu {

    private final NexusAuction plugin;
    private final MenuTemplate template;
    private final UUID seller;
    private final String sellerName;

    public MyListingsMenu(NexusAuction plugin, UUID seller, String sellerName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("listings")), seller, sellerName);
    }

    private MyListingsMenu(NexusAuction plugin, MenuTemplate template, UUID seller, String sellerName) {
        super(plugin, template.title(Placeholders.of("player", sellerName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.seller = seller;
        this.sellerName = sellerName;
        template.configure(this);
    }

    public UUID seller() {
        return seller;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        AuctionService auctions = plugin.auctions();
        List<MenuItem> out = new ArrayList<>();
        for (Listing l : auctions.activeBy(seller)) {
            var stack = AuctionMenus.display(template, l, auctions.placeholders(l), "listing-lines");
            out.add(MenuItem.of(stack, click -> {
                var current = auctions.get(l.id()).filter(Listing::isActive);
                if (current.isEmpty()) {
                    refresh();
                    return;
                }
                boolean own = click.player().getUniqueId().equals(seller);
                if (!own && !plugin.nexus().permissions().has(click.player(), "nexusauction.admin.manage")) {
                    plugin.nexus().coreMessages().send(click.player(), "general.no-permission");
                    return;
                }
                if (own) {
                    AuctionMenu.confirmCancel(plugin, this, click.player(), current.get());
                } else {
                    AuctionMenu.confirmRemove(plugin, this, click.player(), current.get());
                }
            }));
        }
        return out;
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item("empty-item", Placeholders.of("player", sellerName)));
    }

    @Override
    protected void renderFrame() {
        template.apply(this, Placeholders.create().add("player", sellerName)
                .add("count", plugin.auctions().activeBy(seller).size()), Map.of());
    }
}
