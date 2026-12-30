package dev.nexus.auction.menu;

import org.bukkit.event.inventory.ClickType;
import dev.nexus.auction.AuctionCategories;
import dev.nexus.auction.AuctionResult;
import dev.nexus.auction.AuctionService;
import dev.nexus.auction.AuctionSort;
import dev.nexus.auction.Listing;
import dev.nexus.auction.NexusAuction;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import dev.nexus.core.message.Placeholders;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Browses active listings with sort, category filter and search. Clicking another player's listing asks to confirm
 * the purchase; clicking your own asks to cancel it. In moderation mode (staff, {@code /ah admin}) clicking any listing
 * asks to remove it.
 * Plugin actions: cycle-sort, cycle-category, search, clear-search, my-listings, collection, history, sell-item.
 */
public final class AuctionMenu extends PaginatedMenu {

    private final NexusAuction plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final boolean moderation;
    private AuctionSort sort;
    private String search;
    private AuctionCategories.Category category;
    private AuctionService.Filter filter = AuctionService.Filter.NONE;

    public AuctionMenu(NexusAuction plugin, Player viewer, String search) {
        this(plugin, viewer, search, false);
    }

    /** {@code moderation}: staff view where clicking a listing asks to remove it. */
    public AuctionMenu(NexusAuction plugin, Player viewer, String search, boolean moderation) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection(moderation ? "moderation" : "browse")), viewer, search,
                moderation);
    }

    private AuctionMenu(NexusAuction plugin, MenuTemplate template, Player viewer, String search, boolean moderation) {
        super(plugin, template.title(null), template.rows());
        this.moderation = moderation;
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.search = search == null || search.isBlank() ? null : search.trim();
        this.sort = AuctionSort.parse(plugin.settingsFile().getString("menu.default-sort", "newest"), AuctionSort.NEWEST);
        template.configure(this);
    }

    public AuctionSort sort() {
        return sort;
    }

    public String search() {
        return search;
    }

    public AuctionCategories.Category category() {
        return category;
    }

    public AuctionService.Filter filter() {
        return filter;
    }

    /** Sets the listing kind and price range filter (Stage 5). */
    public AuctionMenu filter(AuctionService.Filter filter) {
        this.filter = filter == null ? AuctionService.Filter.NONE : filter;
        return this;
    }

    /** Shows only one category (null = all). */
    public AuctionMenu category(AuctionCategories.Category category) {
        this.category = category;
        return this;
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        AuctionService auctions = plugin.auctions();
        boolean admin = plugin.nexus().permissions().has(viewer, "nexusauction.admin.manage");
        List<MenuItem> out = new ArrayList<>();
        for (Listing l : auctions.active(sort, search, category, filter)) {
            boolean own = l.seller().equals(viewer.getUniqueId());
            boolean auction = auctions.isAuction(l);
            Placeholders ph = auctions.placeholders(l);
            String action = moderation ? "remove-lines" : own ? "own-lines" : auction ? "bid-lines" : "buy-lines";
            String info = auction ? "auction-lines" : "listing-lines";
            var stack = admin
                    ? AuctionMenus.display(template, l, ph, info, action, "admin-lines")
                    : AuctionMenus.display(template, l, ph, info, action);
            out.add(MenuItem.of(stack, click -> onListingClick(click.player(), l.id())));
        }
        return out;
    }

    private void onListingClick(Player player, String id) {
        AuctionService auctions = plugin.auctions();
        var listing = auctions.get(id).filter(Listing::isActive);
        if (listing.isEmpty()) {
            auctions.report(player, AuctionResult.NOT_FOUND, null);
            refresh();
            return;
        }
        Listing l = listing.get();
        Placeholders ph = auctions.placeholders(l);
        if (moderation) {
            confirmRemove(plugin, this, player, l);
            return;
        }
        if (l.seller().equals(player.getUniqueId())) {
            confirmCancel(plugin, this, player, l);
            return;
        }
        if (auctions.isAuction(l)) {
            promptBid(plugin, this, player, l);
            return;
        }
        if (!plugin.nexus().permissions().has(player, "nexusauction.buy")) {
            plugin.nexus().coreMessages().send(player, "general.no-permission");
            return;
        }
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("confirm.buy", "Buy <item> for <price>?"))
                .placeholders(ph)
                .infoItem(AuctionMenus.display(template, l, ph, "listing-lines"))
                .parent(this)
                .onConfirm(p -> auctions.buy(p, l.id()).thenAccept(r -> {
                    auctions.report(p, r, l);
                    if (p.isOnline()) {
                        open(p);
                    }
                }))
                .open(player);
    }

    /**
     * Asks for a bid in chat (the minimum is suggested; typing "min" or nothing but the minimum bids exactly that)
     * and places it. Reopens {@code parent} afterwards.
     */
    static void promptBid(NexusAuction plugin, PaginatedMenu parent, Player player, Listing l) {
        AuctionService auctions = plugin.auctions();
        if (!plugin.nexus().permissions().has(player, "nexusauction.bid")) {
            plugin.nexus().coreMessages().send(player, "general.no-permission");
            return;
        }
        player.closeInventory();
        plugin.nexus().chatInput().request(player, plugin.messages().text("prompt.bid",
                "<gray>Type your bid (at least <min_bid>):", player).replace("<min_bid>",
                plugin.nexus().economy().format(auctions.minimumBid(l)))).thenAccept(input -> {
            if (!player.isOnline()) {
                return;
            }
            if (input.isEmpty()) {
                parent.open(player);
                return;
            }
            String text = input.get().trim();
            double amount = text.equalsIgnoreCase("min") ? auctions.minimumBid(l) : AuctionService.parsePrice(text);
            auctions.placeBid(player, l.id(), amount).thenAccept(r -> {
                auctions.report(player, r, auctions.get(l.id()).orElse(l));
                if (player.isOnline()) {
                    parent.open(player);
                }
            });
        });
    }

    /** Staff: asks to remove a listing; the item goes back to the seller's collection box. */
    static void confirmRemove(NexusAuction plugin, PaginatedMenu parent, Player player, Listing l) {
        AuctionService auctions = plugin.auctions();
        if (!plugin.nexus().permissions().has(player, "nexusauction.admin.manage")) {
            plugin.nexus().coreMessages().send(player, "general.no-permission");
            return;
        }
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("confirm.remove",
                        "Remove <seller>'s listing of <amount>× <item>?"))
                .placeholders(auctions.placeholders(l))
                .infoItem(l.itemCopy())
                .parent(parent)
                .onConfirm(p -> auctions.cancel(p, l.id()).thenAccept(r -> {
                    auctions.report(p, r, l);
                    if (p.isOnline()) {
                        parent.open(p);
                    }
                }))
                .open(player);
    }

    static void confirmCancel(NexusAuction plugin, PaginatedMenu parent, Player player, Listing l) {
        AuctionService auctions = plugin.auctions();
        ConfirmMenu.builder(plugin)
                .question(plugin.messages().file().getString("confirm.cancel", "Cancel your listing of <item>?"))
                .placeholders(auctions.placeholders(l))
                .infoItem(l.itemCopy())
                .parent(parent)
                .onConfirm(p -> auctions.cancel(p, l.id()).thenAccept(r -> {
                    auctions.report(p, r, l);
                    if (p.isOnline()) {
                        parent.open(p);
                    }
                }))
                .open(player);
    }

    @Override
    protected MenuItem emptyItem() {
        return MenuItem.display(template.item(search == null ? "empty-item" : "no-results-item",
                Placeholders.create().add("search", search == null ? "" : search)));
    }

    @Override
    protected void renderFrame() {
        AuctionService auctions = plugin.auctions();
        String none = plugin.messages().file().getString("search-none", "none");
        String all = plugin.messages().file().getString("category-all", "All");
        AuctionCategories.Category nextCategory = auctions.categories().next(category);
        Placeholders ph = Placeholders.create()
                .parsed("sort", label("sort." + sort.id()))
                .parsed("next_sort", label("sort." + sort.next().id()))
                .parsed("category", category == null ? all : category.name())
                .parsed("next_category", nextCategory == null ? all : nextCategory.name())
                .add("search", search == null ? none : search)
                .add("count", auctions.active(sort, search, category, filter).size())
                .parsed("mode", label("filter." + filter.mode().id()))
                .parsed("next_mode", label("filter." + filter.mode().next().id()))
                .add("price_range", filter.hasPriceRange() ? rangeText() : label("filter.any-price"))
                .add("my_listings", auctions.activeBy(viewer.getUniqueId()).size())
                .add("limit", auctions.limitText(viewer))
                .add("collect", auctions.returns(viewer.getUniqueId()).size())
                .add("balance", plugin.nexus().economy().format(plugin.nexus().economy().getBalance(viewer)));
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("cycle-sort", click -> {
            sort = sort.next();
            setPage(0);
            refresh();
        });
        actions.put("cycle-category", click -> {
            category = auctions.categories().next(category);
            setPage(0);
            refresh();
        });
        actions.put("history", click -> new HistoryMenu(plugin, click.player(), click.player().getUniqueId(),
                click.player().getName()).parent(this).open(click.player()));
        actions.put("search", this::promptSearch);
        actions.put("clear-search", click -> {
            search = null;
            setPage(0);
            refresh();
        });
        actions.put("my-listings", click -> new MyListingsMenu(plugin, viewer.getUniqueId(), viewer.getName())
                .parent(this).open(click.player()));
        actions.put("collection", click -> new CollectionMenu(plugin, click.player()).parent(this).open(click.player()));
        actions.put("sell-item", click -> promptSell(click, false));
        actions.put("auction-item", click -> promptSell(click, true));
        actions.put("cycle-mode", click -> {
            filter = filter.mode(filter.mode().next());
            setPage(0);
            refresh();
        });
        actions.put("price-range", MenuItem.clicksIf(filter.hasPriceRange(), this::promptRange, ClickType.RIGHT));
        template.apply(this, ph, actions);
        if (category != null) {
            for (int slot : template.slots('K')) {
                MenuItem current = itemAt(slot);
                if (current != null && current.item() != null) {
                    set(slot, MenuItem.of(current.item().withType(category.icon()), current.action()));
                }
            }
        }
        if (search == null) {
            var filler = template.item("unavailable-item", null);
            for (int slot : template.slots('X')) {
                set(slot, filler);
            }
        }
    }

    private String label(String key) {
        return plugin.messages().file().getString(key, key);
    }

    private void promptSearch(MenuClick click) {
        Player player = click.player();
        player.closeInventory();
        plugin.nexus().chatInput().request(player, plugin.messages().text("prompt.search",
                "<gray>Type an item or player name to search for:", player)).thenAccept(input -> {
            if (!player.isOnline()) {
                return;
            }
            input.ifPresent(text -> search = text.length() > 32 ? text.substring(0, 32) : text);
            setPage(0);
            open(player);
        });
    }

    private String rangeText() {
        var eco = plugin.nexus().economy();
        String min = filter.minPrice() > 0 ? eco.format(filter.minPrice()) : "0";
        String max = filter.maxPrice() < Double.MAX_VALUE ? eco.format(filter.maxPrice()) : "∞";
        return min + " - " + max;
    }

    private void promptRange(MenuClick click) {
        Player player = click.player();
        if (click.isRight() && filter.hasPriceRange()) {
            filter = filter.price(0, 0);
            setPage(0);
            refresh();
            return;
        }
        player.closeInventory();
        plugin.nexus().chatInput().request(player, plugin.messages().text("prompt.price-range",
                "<gray>Type a price range, e.g. <white>100-5k</white>, <white>1k-</white> or <white>any</white>:",
                player)).thenAccept(input -> {
            if (!player.isOnline()) {
                return;
            }
            input.ifPresent(text -> {
                double[] range = AuctionService.Filter.parseRange(text);
                if (range == null) {
                    plugin.messages().send(player, "error.invalid-range");
                } else {
                    filter = filter.price(range[0], range[1] == Double.MAX_VALUE ? 0 : range[1]);
                }
            });
            setPage(0);
            open(player);
        });
    }

    private void promptSell(MenuClick click, boolean bidding) {
        Player player = click.player();
        if (!plugin.nexus().permissions().has(player, bidding ? "nexusauction.bid.create" : "nexusauction.sell")) {
            plugin.nexus().coreMessages().send(player, "general.no-permission");
            return;
        }
        if (player.getInventory().getItemInMainHand().getType().isAir()) {
            plugin.auctions().report(player, AuctionResult.NO_ITEM, null);
            return;
        }
        player.closeInventory();
        plugin.nexus().chatInput().request(player, plugin.messages().text(bidding ? "prompt.starting-bid" : "prompt.price",
                bidding ? "<gray>Type the starting bid for the item in your hand:"
                        : "<gray>Type the price for the item in your hand:", player)).thenAccept(input -> {
            if (!player.isOnline() || input.isEmpty()) {
                return;
            }
            double price = AuctionService.parsePrice(input.get());
            plugin.auctions().create(player, price, 0, bidding).thenAccept(result -> {
                plugin.auctions().report(player, result.result(), result.listing());
                if (player.isOnline()) {
                    open(player);
                }
            });
        });
    }
}
