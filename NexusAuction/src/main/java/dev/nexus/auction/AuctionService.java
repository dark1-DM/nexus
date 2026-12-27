package dev.nexus.auction;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.economy.EconomyResult;
import dev.nexus.core.message.MessageBundle;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.permission.PermissionService;
import dev.nexus.core.util.InventoryUtil;
import dev.nexus.core.util.ItemSerializer;
import dev.nexus.menus.IconPickerMenu;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.logging.Level;

/**
 * The auction house.
 * <p>
 * Listings are shown from memory, but every change that moves an item or money is first written to the database as
 * a conditional update inside a transaction ({@link ListingRepository}). Only when the database confirms it does the
 * item or money move. While a change is being written the listing is "busy" and can't be bought, cancelled or
 * claimed a second time. Money is taken from a buyer before the sale is recorded and given back when the sale can't
 * be recorded, so a failed or lost race never costs anything.
 * <p>
 * All public methods must be called on the main thread; returned futures complete on the main thread.
 */
public final class AuctionService implements Listener {

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final ListingRepository repository;
    private final Map<String, Listing> listings = Collections.synchronizedMap(new LinkedHashMap<>());
    private final Set<String> busy = new HashSet<>();
    private final Map<UUID, Integer> pendingCreates = new HashMap<>();
    /** Bidding state of auction-mode listings (Stage 5); listings without an entry are buy-now. */
    private final Map<String, Bid> bids = new java.util.concurrent.ConcurrentHashMap<>();
    /** Database work still running; {@link #awaitPending} waits for it when the plugin is disabled. */
    private final Set<CompletableFuture<?>> inflight = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private volatile AuctionSettings settings;
    private volatile AuctionCategories categories;
    private volatile MessageBundle messages;
    private Consumer<Void> changeListener = v -> { };

    public AuctionService(Plugin plugin, NexusAPI nexus, ListingRepository repository, AuctionSettings settings,
                          AuctionCategories categories, MessageBundle messages) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.repository = repository;
        this.settings = settings;
        this.categories = categories;
        this.messages = messages;
    }

    public void load(List<Listing> open) {
        synchronized (listings) {
            listings.clear();
            open.forEach(l -> listings.put(l.id(), l));
        }
    }

    public void loadBids(Map<String, Bid> stored) {
        bids.clear();
        bids.putAll(stored);
    }

    /**
     * Waits (up to {@code timeoutMillis}) for listing, purchase, bid and expiry writes that are still running, so a
     * shutdown or reload doesn't cut a sale in half. Returns false when some were still running at the timeout.
     */
    public boolean awaitPending(long timeoutMillis) {
        long end = System.currentTimeMillis() + timeoutMillis;
        while (!inflight.isEmpty()) {
            long left = end - System.currentTimeMillis();
            if (left <= 0) {
                return false;
            }
            try {
                CompletableFuture.allOf(inflight.toArray(new CompletableFuture<?>[0]))
                        .get(left, java.util.concurrent.TimeUnit.MILLISECONDS);
            } catch (java.util.concurrent.TimeoutException e) {
                return false;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            } catch (java.util.concurrent.ExecutionException e) {
                // Failures are reported by the step that ran; only completion matters here.
            }
        }
        return true;
    }

    public int pendingWrites() {
        return inflight.size();
    }

    public void update(AuctionSettings settings, AuctionCategories categories, MessageBundle messages) {
        this.settings = settings;
        this.categories = categories;
        this.messages = messages;
    }

    /** Called after every change (used to refresh open menus). */
    public void onChange(Consumer<Void> listener) {
        this.changeListener = listener;
    }

    public AuctionSettings settings() {
        return settings;
    }

    public AuctionCategories categories() {
        return categories;
    }

    private List<Listing> snapshot() {
        synchronized (listings) {
            return new ArrayList<>(listings.values());
        }
    }

    // ---- queries ----

    public Optional<Listing> get(String id) {
        if (id == null || id.isBlank()) {
            return Optional.empty();
        }
        Listing exact = listings.get(id);
        if (exact != null) {
            return Optional.of(exact);
        }
        String lower = id.toLowerCase(Locale.ROOT);
        List<Listing> matches = snapshot().stream().filter(l -> l.id().startsWith(lower)).toList();
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }

    /** True while a change to this listing is being written to the database. */
    public boolean isBusy(String id) {
        return busy.contains(id);
    }

    public List<Listing> active(AuctionSort sort, String search) {
        return active(sort, search, null);
    }

    /** Listing kinds the browse menu can show (Stage 5 filter). */
    public enum Mode {
        ALL, BUY_NOW, AUCTIONS;

        public Mode next() {
            return values()[(ordinal() + 1) % values().length];
        }

        public String id() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }
    }

    /** Browse filters: listing kind and a price range (current bid for auctions); 0 / max = no bound. */
    public record Filter(Mode mode, double minPrice, double maxPrice) {
        public static final Filter NONE = new Filter(Mode.ALL, 0, Double.MAX_VALUE);

        public boolean hasPriceRange() {
            return minPrice > 0 || maxPrice < Double.MAX_VALUE;
        }

        public Filter mode(Mode m) {
            return new Filter(m, minPrice, maxPrice);
        }

        public Filter price(double min, double max) {
            return new Filter(mode, Math.max(0, min), max <= 0 ? Double.MAX_VALUE : max);
        }

        /**
         * Parses a price range like {@code 100-5k}, {@code 1k-} (at least) or {@code -500} (at most); null when
         * invalid. "any", "all" or "-" clear the range.
         */
        public static double[] parseRange(String text) {
            if (text == null) {
                return null;
            }
            String t = text.trim().toLowerCase(Locale.ROOT).replace(" ", "");
            if (t.equals("any") || t.equals("all") || t.equals("-") || t.isEmpty()) {
                return new double[]{0, Double.MAX_VALUE};
            }
            int dash = t.indexOf('-');
            if (dash < 0) {
                double exact = parsePrice(t);
                return Double.isNaN(exact) ? null : new double[]{exact, exact};
            }
            String a = t.substring(0, dash);
            String b = t.substring(dash + 1);
            double min = a.isEmpty() ? 0 : parsePrice(a);
            double max = b.isEmpty() ? Double.MAX_VALUE : parsePrice(b);
            if (Double.isNaN(min) || Double.isNaN(max) || min > max) {
                return null;
            }
            return new double[]{min, max};
        }
    }

    /** Active listings matching the search, category and filter, sorted. */
    public List<Listing> active(AuctionSort sort, String search, AuctionCategories.Category category, Filter filter) {
        Filter f = filter == null ? Filter.NONE : filter;
        return active(sort, search, category).stream().filter(l -> {
            boolean auction = isAuction(l);
            if (f.mode() == Mode.BUY_NOW && auction || f.mode() == Mode.AUCTIONS && !auction) {
                return false;
            }
            double price = currentPrice(l);
            return price >= f.minPrice() && price <= f.maxPrice();
        }).toList();
    }

    /** True for a listing sold by bidding. */
    public boolean isAuction(Listing l) {
        return bids.containsKey(l.id());
    }

    public Optional<Bid> bid(String listingId) {
        return Optional.ofNullable(bids.get(listingId));
    }

    /** The price a buyer would pay now: the highest bid (or the starting bid), or the buy-now price. */
    public double currentPrice(Listing l) {
        Bid b = bids.get(l.id());
        return b != null && b.hasBids() ? b.amount() : l.price();
    }

    /** The lowest bid accepted now on an auction listing. */
    public double minimumBid(Listing l) {
        Bid b = bids.get(l.id());
        return settings.bidding().minimumAfter(b == null || !b.hasBids() ? 0 : b.amount(), l.price());
    }

    /** Active listings matching the search text and category (null = all), sorted. */
    public List<Listing> active(AuctionSort sort, String search, AuctionCategories.Category category) {
        String q = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        AuctionCategories cats = categories;
        return snapshot().stream().filter(Listing::isActive)
                .filter(l -> q.isEmpty() || matches(l, q))
                .filter(l -> cats.in(l.item(), category))
                .sorted(sort.comparator()).toList();
    }

    static boolean matches(Listing l, String q) {
        if (l.sellerName().toLowerCase(Locale.ROOT).contains(q)) {
            return true;
        }
        return matchesItem(l.item(), q);
    }

    /** True if the item's material or display name contains the (lower-case) text. */
    public static boolean matchesItem(ItemStack item, String q) {
        if (item.getType().name().toLowerCase(Locale.ROOT).replace('_', ' ').contains(q.replace('_', ' '))) {
            return true;
        }
        return itemName(item).toLowerCase(Locale.ROOT).contains(q);
    }

    public List<Listing> activeBy(UUID seller) {
        return snapshot().stream().filter(l -> l.isActive() && l.seller().equals(seller))
                .sorted(AuctionSort.NEWEST.comparator()).toList();
    }

    public List<Listing> returns(UUID seller) {
        return snapshot().stream().filter(l -> l.isReturn() && l.seller().equals(seller))
                .sorted(Collections.reverseOrder(Comparator.comparingLong(Listing::closedAt))).toList();
    }

    public int limit(Player player) {
        return nexus.permissions().getLimit(player, "nexusauction.limit.", "nexusauction-limit", settings.defaultLimit());
    }

    public String limitText(Player player) {
        int limit = limit(player);
        return limit == PermissionService.UNLIMITED ? messages.file().getString("unlimited", "∞") : String.valueOf(limit);
    }

    /** A player's listings and purchases from the database, newest first. */
    public CompletableFuture<List<Listing>> history(UUID player) {
        return onMain(repository.history(player, settings.historySize()));
    }

    /** The latest sales on the server, optionally only items matching {@code search}. */
    public CompletableFuture<List<Listing>> recentSales(String search) {
        String q = search == null ? "" : search.trim().toLowerCase(Locale.ROOT);
        int size = settings.historySize();
        // Filtering needs the item, so read more rows than are shown when searching.
        return onMain(repository.recentSales(q.isEmpty() ? size : size * 10)).thenApply(list -> list.stream()
                .filter(l -> q.isEmpty() || matchesItem(l.item(), q)).limit(size).toList());
    }

    // ---- actions ----

    public record CreateResult(AuctionResult result, Listing listing, double fee) {
    }

    /**
     * Lists {@code amount} items from the player's main hand (0 or more than held = the whole stack). The item leaves
     * the hand straight away and the listing appears once it is stored; if storing fails, the item and the fee are
     * given back.
     */
    public CompletableFuture<CreateResult> create(Player seller, double price, int amount) {
        return create(seller, price, amount, false);
    }

    /**
     * {@code bidding}: the item is sold by auction, {@code price} is the starting bid and the highest bidder wins when
     * it ends (Stage 5).
     */
    public CompletableFuture<CreateResult> create(Player seller, double price, int amount, boolean bidding) {
        if (bidding && (!settings.bidding().enabled() || !seller.hasPermission("nexusauction.bid.create"))) {
            return done(new CreateResult(AuctionResult.BIDDING_DISABLED, null, 0));
        }
        ItemStack hand = seller.getInventory().getItemInMainHand();
        if (hand.getType().isAir() || dev.nexus.menus.LockedItem.is(hand)) {
            return done(new CreateResult(AuctionResult.NO_ITEM, null, 0));
        }
        if (!Double.isFinite(price) || price < settings.minPrice() || price > settings.maxPrice()) {
            return done(new CreateResult(AuctionResult.INVALID_PRICE, null, 0));
        }
        int count = amount <= 0 ? hand.getAmount() : amount;
        if (count > hand.getAmount()) {
            return done(new CreateResult(AuctionResult.INVALID_AMOUNT, null, 0));
        }
        if (settings.blacklist().contains(hand.getType()) && !seller.hasPermission("nexusauction.bypass.blacklist")) {
            return done(new CreateResult(AuctionResult.BLACKLISTED, null, 0));
        }
        if (!settings.allowDamaged() && hand.getItemMeta() instanceof Damageable d && d.hasDamage() && d.getDamage() > 0) {
            return done(new CreateResult(AuctionResult.DAMAGED, null, 0));
        }
        UUID sellerId = seller.getUniqueId();
        int current = activeBy(sellerId).size() + pendingCreates.getOrDefault(sellerId, 0);
        if (!nexus.permissions().withinLimit(seller, "nexusauction.limit.", "nexusauction-limit", settings.defaultLimit(),
                current)) {
            return done(new CreateResult(AuctionResult.LIMIT_REACHED, null, 0));
        }
        if (!nexus.economy().isAvailable()) {
            return done(new CreateResult(AuctionResult.ECONOMY_UNAVAILABLE, null, 0));
        }
        double roundedPrice = AuctionSettings.round(price);
        double fee = seller.hasPermission("nexusauction.bypass.fee") ? 0 : settings.listingFee(roundedPrice);
        if (fee > 0 && !nexus.economy().withdraw(seller, fee).success()) {
            return done(new CreateResult(AuctionResult.CANT_AFFORD_FEE, null, fee));
        }
        ItemStack listed = hand.asQuantity(count);
        if (count == hand.getAmount()) {
            seller.getInventory().setItemInMainHand(null);
        } else {
            hand.setAmount(hand.getAmount() - count);
            seller.getInventory().setItemInMainHand(hand);
        }
        String sellerName = seller.getName();
        Listing listing = Listing.create(sellerId, sellerName, listed, roundedPrice, System.currentTimeMillis(),
                bidding ? settings.bidding().durationMillis() : settings.durationMillis(), fee);
        pendingCreates.merge(sellerId, 1, Integer::sum);
        return thenOnMain(bidding ? repository.insertAuction(listing) : repository.insert(listing), (v, error) -> {
            pendingCreates.computeIfPresent(sellerId, (k, n) -> n <= 1 ? null : n - 1);
            if (error != null) {
                plugin.getLogger().log(Level.SEVERE, "Could not store the auction listing of " + sellerName
                        + "; the item and fee are returned.", error);
                returnItem(sellerId, sellerName, listed);
                if (fee > 0) {
                    refund(sellerId, fee, "listing fee " + listing.id());
                }
                return new CreateResult(AuctionResult.DATABASE_ERROR, null, 0);
            }
            if (bidding) {
                bids.put(listing.id(), Bid.none(listing.id()));
            }
            listings.put(listing.id(), listing);
            if (settings.broadcastNew()) {
                messages.broadcast("auction.broadcast", placeholders(listing));
            }
            plugin.getServer().getPluginManager().callEvent(new dev.nexus.auction.event.AuctionListedEvent(listing));
            changed();
            return new CreateResult(AuctionResult.LISTED, listing, fee);
        });
    }

    /** Buys a listing: money is taken, the sale is recorded, then the seller is paid and the item delivered. */
    public CompletableFuture<AuctionResult> buy(Player buyer, String id) {
        Listing listing = listings.get(id);
        if (listing == null || !listing.isActive() || listing.expiresAt() <= System.currentTimeMillis()) {
            return done(AuctionResult.NOT_FOUND);
        }
        if (busy.contains(id)) {
            return done(AuctionResult.BUSY);
        }
        if (isAuction(listing)) {
            return done(AuctionResult.BIDDING_ONLY);
        }
        if (listing.seller().equals(buyer.getUniqueId())) {
            return done(AuctionResult.OWN_LISTING);
        }
        if (!nexus.economy().isAvailable()) {
            return done(AuctionResult.ECONOMY_UNAVAILABLE);
        }
        if (!InventoryUtil.fits(buyer.getInventory(), listing.item(), listing.item().getAmount())) {
            return done(AuctionResult.INVENTORY_FULL);
        }
        if (!nexus.economy().has(buyer, listing.price())) {
            return done(AuctionResult.NOT_ENOUGH_MONEY);
        }
        EconomyResult paid = nexus.economy().withdraw(buyer, listing.price());
        if (!paid.success()) {
            return done(AuctionResult.NOT_ENOUGH_MONEY);
        }
        busy.add(id);
        UUID buyerId = buyer.getUniqueId();
        String buyerName = buyer.getName();
        double tax = settings.tax(listing.price());
        double net = AuctionSettings.round(listing.price() - tax);
        long now = System.currentTimeMillis();
        boolean sellerOnline = plugin.getServer().getPlayer(listing.seller()) != null;
        Listing sold = listing.sold(buyerId, buyerName, now, sellerOnline, tax);
        return thenOnMain(repository.markSold(sold), (ok, error) -> {
            busy.remove(id);
            if (error != null || !Boolean.TRUE.equals(ok)) {
                refund(buyerId, listing.price(), "purchase of listing " + id);
                if (error != null) {
                    plugin.getLogger().log(Level.SEVERE, "Could not record the sale of auction listing " + id
                            + "; the buyer was refunded.", error);
                    return AuctionResult.DATABASE_ERROR;
                }
                // Someone else (another server sharing the database) got it first.
                listings.remove(id);
                changed();
                return AuctionResult.NOT_FOUND;
            }
            OfflinePlayer seller = plugin.getServer().getOfflinePlayer(listing.seller());
            if (net > 0) {
                EconomyResult received = nexus.economy().deposit(seller, net);
                if (!received.success()) {
                    refund(buyerId, listing.price(), "purchase of listing " + id);
                    repository.revertSale(listing).whenComplete((reverted, e) -> {
                        if (e != null || !Boolean.TRUE.equals(reverted)) {
                            plugin.getLogger().severe("Auction listing " + id + " could not be put back up for sale "
                                    + "after paying the seller failed; it stays marked as sold to " + buyerName + ".");
                        }
                    });
                    return AuctionResult.PAYMENT_FAILED;
                }
            }
            listings.remove(id);
            if (!sold.sellerNotified()) {
                listings.put(sold.id(), sold); // kept until the seller is told on join
            }
            deliver(buyerId, buyerName, listing, now);
            Player onlineSeller = plugin.getServer().getPlayer(listing.seller());
            if (onlineSeller != null) {
                messages.send(onlineSeller, "auction.sold", placeholders(sold).add("buyer", buyerName)
                        .add("money", nexus.economy().format(net)));
                nexus.sounds().play(onlineSeller, "success");
            }
            plugin.getServer().getPluginManager().callEvent(new dev.nexus.auction.event.AuctionSoldEvent(sold, net));
            changed();
            return AuctionResult.BOUGHT;
        });
    }

    /**
     * Bids on an auction listing. The bid is taken from the bidder's balance straight away and held; the previous
     * highest bidder gets their bid back. A bid in the last {@code bidding.snipe-protection} extends the auction so
     * others can answer. When another bid (perhaps on another server) got in first, the bidder is refunded and the
     * listing's bidding state is re-read.
     */
    public CompletableFuture<AuctionResult> placeBid(Player bidder, String id, double amount) {
        Listing listing = listings.get(id);
        long now = System.currentTimeMillis();
        if (listing == null || !listing.isActive() || listing.expiresAt() <= now) {
            return done(AuctionResult.NOT_FOUND);
        }
        Bid previous = bids.get(id);
        if (previous == null) {
            return done(AuctionResult.NOT_FOUND);
        }
        if (busy.contains(id)) {
            return done(AuctionResult.BUSY);
        }
        if (listing.seller().equals(bidder.getUniqueId())) {
            return done(AuctionResult.OWN_LISTING);
        }
        if (previous.hasBids() && bidder.getUniqueId().equals(previous.bidder())) {
            return done(AuctionResult.ALREADY_HIGHEST);
        }
        double bid = AuctionSettings.round(amount);
        if (!Double.isFinite(bid) || bid < minimumBid(listing) || bid > settings.maxPrice()) {
            return done(AuctionResult.BID_TOO_LOW);
        }
        if (!nexus.economy().isAvailable()) {
            return done(AuctionResult.ECONOMY_UNAVAILABLE);
        }
        if (!nexus.economy().has(bidder, bid) || !nexus.economy().withdraw(bidder, bid).success()) {
            return done(AuctionResult.NOT_ENOUGH_MONEY);
        }
        busy.add(id);
        UUID bidderId = bidder.getUniqueId();
        Bid next = previous.next(bid, bidderId, clip(bidder.getName()));
        long window = settings.bidding().snipeWindowMillis();
        long newExpiry = window > 0 && listing.expiresAt() - now < window ? now + window : listing.expiresAt();
        return thenComposeOnMain(repository.placeBid(previous, next, newExpiry), (ok, error) -> {
            busy.remove(id);
            if (error != null || !Boolean.TRUE.equals(ok)) {
                refund(bidderId, bid, "bid on listing " + id);
                if (error != null) {
                    plugin.getLogger().log(Level.SEVERE, "Could not record a bid on auction listing " + id
                            + "; the bidder was refunded.", error);
                    return done(AuctionResult.DATABASE_ERROR);
                }
                // Outbid elsewhere in the meantime (or the auction ended): read the current state.
                return thenOnMain(repository.bid(id), (fresh, e) -> {
                    if (fresh != null) {
                        bids.put(id, fresh);
                    }
                    changed();
                    return AuctionResult.BID_TOO_LOW;
                });
            }
            bids.put(id, next);
            if (newExpiry > listing.expiresAt()) {
                listings.computeIfPresent(id, (k, l) -> l.isActive() ? l.withExpiry(newExpiry) : l);
            }
            if (previous.hasBids()) {
                refund(previous.bidder(), previous.amount(), "outbid on listing " + id);
                Player outbid = plugin.getServer().getPlayer(previous.bidder());
                if (outbid != null) {
                    messages.send(outbid, "auction.outbid", placeholders(listing)
                            .add("money", nexus.economy().format(previous.amount())));
                    nexus.sounds().play(outbid, "error");
                }
            }
            Player seller = plugin.getServer().getPlayer(listing.seller());
            if (seller != null) {
                messages.send(seller, "auction.new-bid", placeholders(listing));
            }
            changed();
            return done(AuctionResult.BID_PLACED);
        });
    }

    /** Ends a due auction that has bids: the highest bidder gets the item and the seller the bid minus tax. */
    private void finishAuction(Listing l, long now) {
        boolean sellerOnline = plugin.getServer().getPlayer(l.seller()) != null;
        busy.add(l.id());
        thenOnMain(repository.finishAuction(l.id(), now, sellerOnline, settings::tax), (finalBid, error) -> {
            busy.remove(l.id());
            if (error != null) {
                plugin.getLogger().log(Level.WARNING, "Could not end auction " + l.id() + "; trying again later.", error);
                return null;
            }
            if (finalBid == null) {
                // Extended by a late bid elsewhere, or already ended by another server: re-read on the next check.
                repository.bid(l.id()).thenAccept(fresh -> runMain(() -> {
                    if (fresh != null) {
                        bids.put(l.id(), fresh);
                    }
                }));
                return null;
            }
            bids.remove(l.id());
            double price = finalBid.amount();
            double tax = settings.tax(price);
            double net = AuctionSettings.round(price - tax);
            Listing sold = new Listing(l.id(), l.seller(), l.sellerName(), l.item(), price, l.createdAt(), l.expiresAt(),
                    Listing.Status.SOLD, finalBid.bidder(), finalBid.bidderName(), now, true, sellerOnline, l.fee(), tax,
                    null);
            if (net > 0 && !nexus.economy().deposit(plugin.getServer().getOfflinePlayer(l.seller()), net).success()) {
                plugin.getLogger().severe("Auction " + l.id() + " was won by " + finalBid.bidderName()
                        + " but paying the seller " + l.sellerName() + " " + net + " failed; pay them by hand.");
            }
            listings.remove(l.id());
            if (!sold.sellerNotified()) {
                listings.put(sold.id(), sold);
            }
            deliver(finalBid.bidder(), finalBid.bidderName(), l, now);
            Player winner = plugin.getServer().getPlayer(finalBid.bidder());
            if (winner != null) {
                messages.send(winner, "auction.won", placeholders(sold));
                nexus.sounds().play(winner, "purchase");
            }
            Player seller = plugin.getServer().getPlayer(l.seller());
            if (seller != null) {
                messages.send(seller, "auction.sold", placeholders(sold).add("buyer", finalBid.bidderName())
                        .add("money", nexus.economy().format(net)));
                nexus.sounds().play(seller, "success");
            }
            plugin.getServer().getPluginManager().callEvent(new dev.nexus.auction.event.AuctionSoldEvent(sold, net));
            changed();
            return null;
        });
    }

    /** Gives a bought item to the buyer, or keeps it in their collection box when it doesn't fit (or they left). */
    private void deliver(UUID buyerId, String buyerName, Listing from, long now) {
        Player buyer = plugin.getServer().getPlayer(buyerId);
        ItemStack item = from.itemCopy();
        int amount = from.item().getAmount();
        if (buyer != null && InventoryUtil.fits(buyer.getInventory(), item, amount)) {
            InventoryUtil.give(buyer.getInventory(), item, amount);
            return;
        }
        storeInBox(Listing.delivery(buyerId, buyerName, item, from, now));
        if (buyer != null) {
            messages.send(buyer, "auction.delivered-to-box", placeholders(from));
        }
    }

    /** Gives an item back to a player (dropping what doesn't fit at their feet), or boxes it when they are offline. */
    private void returnItem(UUID owner, String name, ItemStack item) {
        Player player = plugin.getServer().getPlayer(owner);
        if (player != null) {
            int left = InventoryUtil.give(player.getInventory(), item, item.getAmount());
            if (left > 0) {
                player.getWorld().dropItemNaturally(player.getLocation(), item.asQuantity(left));
            }
            return;
        }
        long now = System.currentTimeMillis();
        storeInBox(new Listing(UUID.randomUUID().toString(), owner, name, item, 0, now, now, Listing.Status.DELIVERY,
                null, null, now, false, true, 0, 0, null));
    }

    private void storeInBox(Listing box) {
        listings.put(box.id(), box);
        repository.insert(box).whenComplete((v, e) -> {
            if (e != null) {
                plugin.getLogger().log(Level.SEVERE, "Could not store an auction item for " + box.sellerName()
                        + " in their collection box. Item (base64): " + ItemSerializer.toBase64(box.item()), e);
            }
        });
    }

    private void refund(UUID player, double amount, String what) {
        EconomyResult refund = nexus.economy().deposit(plugin.getServer().getOfflinePlayer(player), amount);
        if (!refund.success()) {
            plugin.getLogger().severe("Auction refund of " + amount + " to " + player + " failed (" + what + ").");
        }
    }

    /**
     * Cancels a listing. The seller's own cancel returns the item straight away when they have room, otherwise it
     * goes to their box. A listing cancelled by staff ({@code nexusauction.admin.manage}) is "removed": the item goes
     * to the seller's box, the seller is told, and the removal is written to the admin log.
     */
    public CompletableFuture<AuctionResult> cancel(CommandSender actor, String id) {
        return cancel(actor, id, null);
    }

    public CompletableFuture<AuctionResult> cancel(CommandSender actor, String id, String reason) {
        Listing listing = listings.get(id);
        if (listing == null || !listing.isActive()) {
            return done(AuctionResult.NOT_FOUND);
        }
        if (busy.contains(id)) {
            return done(AuctionResult.BUSY);
        }
        boolean own = actor instanceof Player p && p.getUniqueId().equals(listing.seller());
        if (!own && !nexus.permissions().has(actor, "nexusauction.admin.manage")) {
            return done(AuctionResult.NOT_ALLOWED);
        }
        Bid bidState = bids.get(id);
        if (own && bidState != null && bidState.hasBids()) {
            return done(AuctionResult.HAS_BIDS);
        }
        busy.add(id);
        boolean sellerOnline = plugin.getServer().getPlayer(listing.seller()) != null;
        long now = System.currentTimeMillis();
        Listing closed = own
                ? listing.close(Listing.Status.CANCELLED, now, null).notified(true)
                : listing.close(Listing.Status.REMOVED, now, clip(actor.getName())).notified(sellerOnline);
        return thenComposeOnMain(repository.close(closed), (ok, error) -> {
            busy.remove(id);
            if (error != null) {
                plugin.getLogger().log(Level.SEVERE, "Could not cancel auction listing " + id, error);
                return done(AuctionResult.DATABASE_ERROR);
            }
            if (!Boolean.TRUE.equals(ok)) {
                listings.remove(id);
                changed();
                return done(AuctionResult.NOT_FOUND);
            }
            listings.put(closed.id(), closed);
            Bid held = bids.remove(id);
            if (held != null && held.hasBids()) {
                // Staff removed an auction with bids: the highest bidder gets their bid back.
                refund(held.bidder(), held.amount(), "removed auction " + id);
                Player bidder = plugin.getServer().getPlayer(held.bidder());
                if (bidder != null) {
                    messages.send(bidder, "auction.bid-refunded", placeholders(listing)
                            .add("money", nexus.economy().format(held.amount())));
                }
            }
            changed();
            Player seller = plugin.getServer().getPlayer(listing.seller());
            if (!own) {
                nexus.audit().record(actor, plugin, "auction.remove", listing.sellerName(),
                        listing.item().getAmount() + "x " + itemName(listing.item()) + " for " + listing.price()
                                + (reason == null || reason.isBlank() ? "" : " - " + reason));
                if (seller != null) {
                    messages.send(seller, "auction.removed-by-staff", placeholders(closed));
                }
                return done(AuctionResult.REMOVED);
            }
            if (seller != null && InventoryUtil.fits(seller.getInventory(), listing.item(), listing.item().getAmount())) {
                return claim(seller, closed.id()).thenApply(r -> r == AuctionResult.CLAIMED
                        ? AuctionResult.CANCELLED : AuctionResult.CANCELLED_TO_BOX);
            }
            return done(AuctionResult.CANCELLED_TO_BOX);
        });
    }

    /** Removes every active listing of a seller (staff). Completes with the number removed. */
    public CompletableFuture<Integer> removeAll(CommandSender actor, UUID seller, String reason) {
        CompletableFuture<Integer> chain = CompletableFuture.completedFuture(0);
        for (Listing l : activeBy(seller)) {
            chain = chain.thenCompose(n -> cancel(actor, l.id(), reason).thenApply(r -> r.success() ? n + 1 : n));
        }
        return chain;
    }

    /** Takes an item out of the collection box. */
    public CompletableFuture<AuctionResult> claim(Player player, String id) {
        Listing listing = listings.get(id);
        if (listing == null || !listing.isReturn() || !listing.seller().equals(player.getUniqueId())) {
            return done(AuctionResult.NOT_FOUND);
        }
        if (busy.contains(id)) {
            return done(AuctionResult.BUSY);
        }
        if (!InventoryUtil.fits(player.getInventory(), listing.item(), listing.item().getAmount())) {
            return done(AuctionResult.INVENTORY_FULL);
        }
        busy.add(id);
        UUID playerId = player.getUniqueId();
        return thenOnMain(repository.markClaimed(listing), (ok, error) -> {
            busy.remove(id);
            if (error != null) {
                plugin.getLogger().log(Level.SEVERE, "Could not collect auction item " + id, error);
                return AuctionResult.DATABASE_ERROR;
            }
            if (!Boolean.TRUE.equals(ok)) {
                listings.remove(id);
                changed();
                return AuctionResult.NOT_FOUND;
            }
            Player online = plugin.getServer().getPlayer(playerId);
            if (online == null) {
                // Left while the claim was being stored: keep it in the box.
                repository.save(listing);
                return AuctionResult.NOT_FOUND;
            }
            listings.remove(id);
            returnItem(playerId, online.getName(), listing.itemCopy());
            changed();
            return AuctionResult.CLAIMED;
        });
    }

    /** Claims as many returned items as fit. Completes with {claimed, left}. */
    public CompletableFuture<int[]> claimAll(Player player) {
        CompletableFuture<int[]> chain = CompletableFuture.completedFuture(new int[]{0, 0});
        for (Listing l : returns(player.getUniqueId())) {
            chain = chain.thenCompose(counts -> claim(player, l.id()).thenApply(r -> {
                if (r == AuctionResult.CLAIMED) {
                    counts[0]++;
                } else {
                    counts[1]++;
                }
                return counts;
            }));
        }
        return chain;
    }

    /** Moves listings past their end time into their sellers' collection boxes. */
    public int expireDue() {
        return expireDue(System.currentTimeMillis());
    }

    /** Starts expiring listings that end at or before {@code now}; returns how many were due. */
    public int expireDue(long now) {
        int due = 0;
        for (Listing l : snapshot()) {
            if (!l.isActive() || l.expiresAt() > now || busy.contains(l.id())) {
                continue;
            }
            due++;
            Bid b = bids.get(l.id());
            if (b != null && b.hasBids()) {
                finishAuction(l, now);
                continue;
            }
            busy.add(l.id());
            Listing closed = l.close(Listing.Status.EXPIRED, now, null);
            thenOnMain(repository.close(closed), (ok, error) -> {
                busy.remove(l.id());
                if (error != null) {
                    plugin.getLogger().log(Level.WARNING, "Could not expire auction listing " + l.id()
                            + "; trying again later.", error);
                    return null;
                }
                if (Boolean.TRUE.equals(ok)) {
                    bids.remove(l.id());
                    listings.put(closed.id(), closed);
                    Player seller = plugin.getServer().getPlayer(l.seller());
                    if (seller != null) {
                        messages.send(seller, "auction.expired", placeholders(closed));
                    }
                } else {
                    listings.remove(l.id());
                }
                changed();
                return null;
            });
        }
        return due;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        // Delay a little so the message isn't lost among join messages.
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> notifyOffline(player), 40L);
    }

    /** Tells a player about sales and staff removals made while they were offline and items waiting in their box. */
    public void notifyOffline(Player joined) {
        // Look the player up again: they may have left (or rejoined) since the delayed task was scheduled.
        Player player = plugin.getServer().getPlayer(joined.getUniqueId());
        if (player == null) {
            return;
        }
        int count = 0;
        int removed = 0;
        double total = 0;
        for (Listing l : snapshot()) {
            if (l.sellerNotified() || !l.seller().equals(player.getUniqueId())) {
                continue;
            }
            if (l.status() == Listing.Status.SOLD) {
                count++;
                total += l.price() - l.tax();
                listings.remove(l.id());
                repository.save(l.withNotified());
            } else if (l.status() == Listing.Status.REMOVED) {
                removed++;
                Listing done = l.withNotified();
                listings.put(done.id(), done);
                repository.save(done);
            }
        }
        if (count > 0) {
            messages.send(player, "auction.sold-offline", Placeholders.create().add("count", count)
                    .add("money", nexus.economy().format(AuctionSettings.round(total))));
        }
        if (removed > 0) {
            messages.send(player, "auction.removed-offline", Placeholders.of("count", removed));
        }
        int waiting = returns(player.getUniqueId()).size();
        if (waiting > 0) {
            messages.send(player, "auction.items-waiting", Placeholders.of("count", waiting));
        }
    }

    private void changed() {
        changeListener.accept(null);
    }

    // ---- main-thread plumbing ----

    private static <T> CompletableFuture<T> done(T value) {
        return CompletableFuture.completedFuture(value);
    }

    /** Always runs on a later tick (also when the database answered instantly), so results arrive in one order. */
    private void runMain(Runnable task) {
        if (plugin.isEnabled()) {
            plugin.getServer().getScheduler().runTask(plugin, task);
        } else {
            task.run();
        }
    }

    private <T> CompletableFuture<T> onMain(CompletableFuture<T> future) {
        return thenOnMain(future, (v, e) -> {
            if (e != null) {
                throw new CompletionException(e);
            }
            return v;
        });
    }

    /** Runs {@code step} on the main thread with the result (or error) of {@code future}. */
    private <T, R> CompletableFuture<R> thenOnMain(CompletableFuture<T> future, BiFunction<T, Throwable, R> step) {
        CompletableFuture<R> out = new CompletableFuture<>();
        inflight.add(out);
        out.whenComplete((v, e) -> inflight.remove(out));
        future.whenComplete((value, error) -> runMain(() -> {
            try {
                out.complete(step.apply(value, unwrap(error)));
            } catch (RuntimeException e) {
                out.completeExceptionally(e);
            }
        }));
        return out;
    }

    private <T, R> CompletableFuture<R> thenComposeOnMain(CompletableFuture<T> future,
                                                         BiFunction<T, Throwable, CompletableFuture<R>> step) {
        return thenOnMain(future, step).thenCompose(f -> f);
    }

    private static Throwable unwrap(Throwable e) {
        while (e instanceof CompletionException && e.getCause() != null) {
            e = e.getCause();
        }
        return e;
    }

    private static String clip(String name) {
        return name.length() > 16 ? name.substring(0, 16) : name;
    }

    // ---- display ----

    public static String itemName(ItemStack item) {
        var meta = item.getItemMeta();
        if (meta != null && meta.hasDisplayName()) {
            return TextFormatter.plain(meta.displayName());
        }
        return IconPickerMenu.pretty(item.getType());
    }

    public String categoryName(ItemStack item) {
        return categories.of(item).map(AuctionCategories.Category::name)
                .orElse(messages.file().getString("category-none", "Other"));
    }

    public Placeholders placeholders(Listing l) {
        long left = Math.max(0, l.expiresAt() - System.currentTimeMillis());
        double tax = l.status() == Listing.Status.SOLD ? l.tax() : settings.tax(l.price());
        return Placeholders.create()
                .add("id", l.shortId())
                .add("item", itemName(l.item()))
                .add("amount", l.item().getAmount())
                .add("price", nexus.economy().format(l.price()))
                .add("tax", nexus.economy().format(tax))
                .add("fee", nexus.economy().format(l.fee()))
                .add("seller", l.sellerName())
                .add("buyer", l.buyerName() == null ? "" : l.buyerName())
                .add("removed_by", l.removedBy() == null ? "" : l.removedBy())
                .parsed("category", categoryName(l.item()))
                .add("time_left", nexus.time().formatMillis(left))
                .add("bid", nexus.economy().format(currentPrice(l)))
                .add("bids", bids.containsKey(l.id()) ? bids.get(l.id()).count() : 0)
                .add("bidder", bids.containsKey(l.id()) && bids.get(l.id()).hasBids()
                        ? bids.get(l.id()).bidderName() : messages.file().getString("no-bidder", "nobody"))
                .add("min_bid", l.isActive() && bids.containsKey(l.id()) ? nexus.economy().format(minimumBid(l)) : "-")
                .parsed("mode", messages.file().getString(bids.containsKey(l.id()) ? "mode.auction" : "mode.buy-now",
                        bids.containsKey(l.id()) ? "Auction" : "Buy now"))
                .add("date", nexus.time().formatDateTime(l.closedAt() > 0 ? l.closedAt() : l.createdAt()));
    }

    public void report(CommandSender sender, AuctionResult result, Listing listing) {
        Placeholders ph = listing == null ? Placeholders.create() : placeholders(listing);
        ph.add("min", nexus.economy().format(settings.minPrice())).add("max", nexus.economy().format(settings.maxPrice()));
        if (sender instanceof Player p) {
            ph.add("limit", limitText(p)).add("balance", nexus.economy().format(nexus.economy().getBalance(p)));
        }
        messages.send(sender, result.messageKey(), ph);
        if (sender instanceof Player p) {
            nexus.sounds().play(p, result == AuctionResult.BOUGHT ? "purchase" : result.success() ? "success" : "error");
        }
    }

    /**
     * Parses prices like {@code 250}, {@code 1.5k}, {@code 2m}, {@code 1b}. Returns NaN when invalid.
     */
    public static double parsePrice(String text) {
        if (text == null || text.isBlank()) {
            return Double.NaN;
        }
        String t = text.trim().toLowerCase(Locale.ROOT).replace(",", "");
        double mult = 1;
        char last = t.charAt(t.length() - 1);
        if (last == 'k' || last == 'm' || last == 'b') {
            mult = last == 'k' ? 1_000 : last == 'm' ? 1_000_000 : 1_000_000_000;
            t = t.substring(0, t.length() - 1);
        }
        try {
            double v = Double.parseDouble(t) * mult;
            return Double.isFinite(v) && v > 0 ? v : Double.NaN;
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}
