package dev.nexus.auction.menu;

import dev.nexus.auction.AuctionService;
import dev.nexus.auction.AuctionSettings;
import dev.nexus.auction.Listing;
import dev.nexus.auction.NexusAuction;
import dev.nexus.core.message.Placeholders;
import dev.nexus.menus.MenuClick;
import dev.nexus.menus.MenuItem;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.PaginatedMenu;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Two views of the auction history, read from the database (a loading icon shows meanwhile):
 * a player's own transactions (listed, sold, bought, expired, cancelled, removed) and the server's latest sales
 * (with an optional item search, useful as a price check).
 * Plugin actions: toggle-view, search, clear-search.
 */
public final class HistoryMenu extends PaginatedMenu {

    private final NexusAuction plugin;
    private final MenuTemplate template;
    private final Player viewer;
    private final UUID target;
    private final String targetName;
    private boolean sales;
    private String search;
    private List<Listing> rows;
    private int generation;

    /** A player's own history. */
    public HistoryMenu(NexusAuction plugin, Player viewer, UUID target, String targetName) {
        this(plugin, MenuTemplate.from(plugin.menus().getSection("history")), viewer, target, targetName, false, null);
    }

    /** The server's latest sales, optionally filtered by item. */
    public static HistoryMenu sales(NexusAuction plugin, Player viewer, String search) {
        return new HistoryMenu(plugin, MenuTemplate.from(plugin.menus().getSection("history")), viewer,
                viewer.getUniqueId(), viewer.getName(), true, search);
    }

    private HistoryMenu(NexusAuction plugin, MenuTemplate template, Player viewer, UUID target, String targetName,
                        boolean sales, String search) {
        super(plugin, template.title(Placeholders.of("player", targetName)), template.rows());
        this.plugin = plugin;
        this.template = template;
        this.viewer = viewer;
        this.target = target;
        this.targetName = targetName;
        this.sales = sales;
        this.search = search == null || search.isBlank() ? null : search.trim();
        template.configure(this);
        load();
    }

    public boolean showsSales() {
        return sales;
    }

    /** True once the rows have been read from the database. */
    public boolean loaded() {
        return rows != null;
    }

    private void load() {
        rows = null;
        int ticket = ++generation;
        var future = sales ? plugin.auctions().recentSales(search) : plugin.auctions().history(target);
        future.whenComplete((list, error) -> {
            if (ticket != generation) {
                return; // the view changed meanwhile
            }
            if (error != null) {
                plugin.getLogger().warning("Could not read the auction history: " + error.getMessage());
                rows = List.of();
            } else {
                rows = list;
            }
            refresh();
        });
    }

    @Override
    protected List<Integer> contentSlots() {
        return template.slots('.');
    }

    @Override
    protected List<MenuItem> entries() {
        if (rows == null) {
            return List.of();
        }
        AuctionService auctions = plugin.auctions();
        List<MenuItem> out = new ArrayList<>();
        for (Listing l : rows) {
            Placeholders ph = auctions.placeholders(l);
            ph.add("net", plugin.nexus().economy().format(AuctionSettings.round(l.price() - l.tax())));
            out.add(MenuItem.display(AuctionMenus.display(template, l, ph, linesFor(l))));
        }
        return out;
    }

    private String linesFor(Listing l) {
        if (sales) {
            return "sale-lines";
        }
        return switch (l.status()) {
            case SOLD -> target.equals(l.seller()) ? "sold-lines" : "bought-lines";
            case ACTIVE -> "active-lines";
            case EXPIRED -> "expired-lines";
            case CANCELLED -> "cancelled-lines";
            case REMOVED -> "removed-lines";
            case DELIVERY -> "bought-lines";
        };
    }

    @Override
    protected MenuItem emptyItem() {
        if (rows == null) {
            return MenuItem.display(template.item("loading-item", null));
        }
        return MenuItem.display(template.item(sales ? "no-sales-item" : "empty-item",
                Placeholders.create().add("player", targetName).add("search", search == null ? "" : search)));
    }

    @Override
    protected void renderFrame() {
        double earned = 0;
        double spent = 0;
        int sold = 0;
        int bought = 0;
        if (rows != null && !sales) {
            for (Listing l : rows) {
                if (l.status() != Listing.Status.SOLD) {
                    continue;
                }
                if (target.equals(l.seller())) {
                    sold++;
                    earned += l.price() - l.tax();
                } else {
                    bought++;
                    spent += l.price();
                }
            }
        }
        String none = plugin.messages().file().getString("search-none", "none");
        Placeholders ph = Placeholders.create()
                .add("player", targetName)
                .parsed("view", plugin.messages().file().getString(sales ? "history.view-sales" : "history.view-own",
                        sales ? "Server sales" : "Your history"))
                .parsed("other_view", plugin.messages().file().getString(sales ? "history.view-own" : "history.view-sales",
                        sales ? "Your history" : "Server sales"))
                .add("search", search == null ? none : search)
                .add("sold", sold)
                .add("bought", bought)
                .add("earned", plugin.nexus().economy().format(AuctionSettings.round(earned)))
                .add("spent", plugin.nexus().economy().format(AuctionSettings.round(spent)))
                .add("count", rows == null ? 0 : rows.size());
        Map<String, Consumer<MenuClick>> actions = new HashMap<>();
        actions.put("toggle-view", click -> {
            sales = !sales;
            setPage(0);
            load();
            refresh();
        });
        actions.put("search", this::promptSearch);
        actions.put("clear-search", click -> {
            search = null;
            setPage(0);
            load();
            refresh();
        });
        template.apply(this, ph, actions);
        if (!sales) {
            var filler = template.item("unavailable-item", null);
            for (int slot : template.slots('F')) {
                set(slot, filler);
            }
            for (int slot : template.slots('X')) {
                set(slot, filler);
            }
        } else if (search == null) {
            var filler = template.item("unavailable-item", null);
            for (int slot : template.slots('X')) {
                set(slot, filler);
            }
        }
    }

    private void promptSearch(MenuClick click) {
        Player player = click.player();
        player.closeInventory();
        plugin.nexus().chatInput().request(player, plugin.messages().text("prompt.search-sales",
                "<gray>Type an item name to see what it sold for:", player)).thenAccept(input -> {
            if (!player.isOnline()) {
                return;
            }
            input.ifPresent(text -> search = text.length() > 32 ? text.substring(0, 32) : text);
            setPage(0);
            load();
            open(player);
        });
    }
}
