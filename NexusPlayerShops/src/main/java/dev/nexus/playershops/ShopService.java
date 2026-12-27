package dev.nexus.playershops;

import dev.nexus.core.api.NexusAPI;
import dev.nexus.core.event.DealCompletedEvent;
import dev.nexus.core.ledger.LedgerService.Leg;
import dev.nexus.core.ledger.MoneyJournal;
import dev.nexus.core.social.BlockList;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.plugin.Plugin;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.logging.Level;

/** Virtual player shops: stock is held by the shop, money goes through the money journal, items arrive as deliveries. */
public final class ShopService {

    public enum Result { OK, INVALID_ITEM, BANNED_ITEM, PRICE, FULL, NOT_FOUND, NOT_YOURS, NO_STOCK, OWN_SHOP, CLOSED, BLOCKED, NO_FUNDS, NOT_SAFE, BUSY, FAILED }

    static final String SCOPE = "playershops";

    private final Plugin plugin;
    private final NexusAPI nexus;
    private final ShopStore store;
    private volatile ShopSettings settings;
    private volatile boolean ready;
    private final java.util.Map<UUID, Semaphore> busy = new ConcurrentHashMap<>();

    public ShopService(Plugin plugin, NexusAPI nexus, ShopStore store, ShopSettings settings) {
        this.plugin = plugin;
        this.nexus = nexus;
        this.store = store;
        this.settings = settings;
        nexus.journal().register(SCOPE, "buy", new MoneyJournal.Handler() {
            @Override
            public void commit(Connection c, MoneyJournal.Entry e) throws SQLException {
                Buy b = Buy.parse(e.data());
                long now = System.currentTimeMillis();
                String item = store.encodedItem(c, b.listing);
                if (item == null) {
                    throw new SQLException("listing " + b.listing + " is gone");
                }
                store.addDelivery(c, b.buyer, item, b.qty, "purchase", now);
                store.sale(c, b.seller, b.buyer, ShopStore.decode(item).getType().name(), b.qty, b.total, b.tax, now);
            }

            @Override
            public void rollback(MoneyJournal.Entry e) {
                Buy b = Buy.parse(e.data());
                try {
                    nexus.database().transaction(c -> {
                        store.restock(c, b.listing, b.qty);
                        return null;
                    });
                } catch (SQLException ex) {
                    plugin.getLogger().log(Level.SEVERE, "Could not return " + b.qty + " pieces of listing " + b.listing + " to stock", ex);
                }
            }
        });
    }

    /** What one purchase is, carried in the journal intent. */
    record Buy(long listing, UUID seller, UUID buyer, int qty, long price, long total, long tax) {
        String format() {
            return listing + "|" + seller + "|" + buyer + "|" + qty + "|" + price + "|" + total + "|" + tax;
        }

        static Buy parse(String s) {
            String[] p = s.split("\\|", -1);
            return new Buy(Long.parseLong(p[0]), UUID.fromString(p[1]), UUID.fromString(p[2]), Integer.parseInt(p[3]), Long.parseLong(p[4]), Long.parseLong(p[5]), Long.parseLong(p[6]));
        }
    }

    public ShopStore store() {
        return store;
    }

    public ShopSettings settings() {
        return settings;
    }

    public void update(ShopSettings s) {
        this.settings = s;
    }

    /** Settles purchases a crash left open. Blocking. */
    public int recover() {
        int n = nexus.journal().recover(SCOPE);
        ready = nexus.economy().isAvailable();
        return n;
    }

    public boolean ready() {
        return ready && nexus.journal().durable();
    }

    // ---- item rules ----

    public Result check(ItemStack stack) {
        if (stack == null || stack.getType().isAir() || stack.getAmount() < 1) {
            return Result.INVALID_ITEM;
        }
        if (settings.bannedItems().contains(stack.getType())) {
            return Result.BANNED_ITEM;
        }
        var meta = stack.getItemMeta();
        if (meta instanceof BundleMeta bm && bm.hasItems()) {
            return Result.INVALID_ITEM;
        }
        if (meta instanceof BlockStateMeta bsm && bsm.hasBlockState() && bsm.getBlockState() instanceof org.bukkit.block.Container cont && !cont.getInventory().isEmpty()) {
            return Result.INVALID_ITEM;
        }
        if (stack.asOne().serializeAsBytes().length > settings.maxItemBytes()) {
            return Result.INVALID_ITEM;
        }
        return Result.OK;
    }

    public long tax(long total) {
        return nexus.economy().floorCents(total * settings.taxPercent() / 100);
    }

    // ---- selling ----

    /** Puts {@code qty} pieces of {@code template} on sale. The caller has already taken them from the player and gives them back when this does not return OK. */
    public CompletableFuture<Result> list(Player owner, ItemStack template, int qty, long priceCents) {
        Result item = check(template);
        if (item != Result.OK) {
            return CompletableFuture.completedFuture(item);
        }
        if (priceCents < settings.minPriceCents() || priceCents > settings.maxPriceCents() || !nexus.economy().holdsCents(priceCents)) {
            return CompletableFuture.completedFuture(Result.PRICE);
        }
        return store.countListings(owner.getUniqueId()).thenCompose(n -> {
            if (n >= settings.maxListings()) {
                return CompletableFuture.completedFuture(Result.FULL);
            }
            return store.addListing(owner.getUniqueId(), owner.getName(), template, priceCents, qty, System.currentTimeMillis()).thenApply(id -> Result.OK);
        });
    }

    public CompletableFuture<Result> restock(Player owner, long id, ItemStack held, int qty) {
        return store.listing(id).thenCompose(l -> {
            if (l.isEmpty()) {
                return CompletableFuture.completedFuture(Result.NOT_FOUND);
            }
            if (!l.get().owner().equals(owner.getUniqueId())) {
                return CompletableFuture.completedFuture(Result.NOT_YOURS);
            }
            if (!l.get().item().isSimilar(held.asOne())) {
                return CompletableFuture.completedFuture(Result.INVALID_ITEM);
            }
            return store.addStock(id, owner.getUniqueId(), qty).thenApply(ok -> ok ? Result.OK : Result.FAILED);
        });
    }

    public CompletableFuture<Result> price(Player owner, long id, long cents) {
        if (cents < settings.minPriceCents() || cents > settings.maxPriceCents() || !nexus.economy().holdsCents(cents)) {
            return CompletableFuture.completedFuture(Result.PRICE);
        }
        return store.setPrice(id, owner.getUniqueId(), cents).thenApply(ok -> ok ? Result.OK : Result.NOT_YOURS);
    }

    /** Takes stock back (0 = everything) and removes the listing when it is empty. Items arrive as a delivery. */
    public CompletableFuture<Integer> takeBack(Player owner, long id, int qty, boolean remove) {
        return store.takeBack(id, owner.getUniqueId(), qty, remove, System.currentTimeMillis());
    }

    // ---- buying ----

    private Semaphore gate(UUID id) {
        return busy.computeIfAbsent(id, k -> new Semaphore(1));
    }

    public void forget(UUID id) {
        busy.remove(id);
    }

    public CompletableFuture<Result> buy(Player buyer, long listingId, int qty) {
        if (qty < 1) {
            return CompletableFuture.completedFuture(Result.INVALID_ITEM);
        }
        if (!ready()) {
            return CompletableFuture.completedFuture(Result.NOT_SAFE);
        }
        Semaphore g = gate(buyer.getUniqueId());
        if (!g.tryAcquire()) {
            return CompletableFuture.completedFuture(Result.BUSY);
        }
        return store.listing(listingId).thenCompose(opt -> {
            if (opt.isEmpty()) {
                return CompletableFuture.completedFuture(Result.NOT_FOUND);
            }
            Listing l = opt.get();
            if (l.owner().equals(buyer.getUniqueId())) {
                return CompletableFuture.completedFuture(Result.OWN_SHOP);
            }
            BlockList list = plugin.getServer().getServicesManager().load(BlockList.class);
            if (list != null && (list.blocked(l.owner(), buyer.getUniqueId()) || list.blocked(buyer.getUniqueId(), l.owner()))) {
                return CompletableFuture.completedFuture(Result.BLOCKED);
            }
            return store.shop(l.owner()).thenCompose(shop -> {
                if (shop.isEmpty() || !shop.get().open()) {
                    return CompletableFuture.completedFuture(Result.CLOSED);
                }
                if (l.stock() < qty) {
                    return CompletableFuture.completedFuture(Result.NO_STOCK);
                }
                long total;
                try {
                    total = Math.multiplyExact(l.priceCents(), (long) qty);
                } catch (ArithmeticException e) {
                    return CompletableFuture.completedFuture(Result.PRICE);
                }
                long tax = tax(total);
                Buy b = new Buy(l.id(), l.owner(), buyer.getUniqueId(), qty, l.priceCents(), total, tax);
                List<Leg> legs = List.of(new Leg(buyer.getUniqueId(), -total / 100.0), new Leg(l.owner(), (total - tax) / 100.0));
                return nexus.journal().run(SCOPE, "buy", b.format(), "player shop purchase", legs, c -> store.reserve(c, l.id(), qty, l.priceCents())).thenApply(o -> {
                    if (o.ok()) {
                        return Result.OK;
                    }
                    if ("refused".equals(o.error())) {
                        return Result.NO_STOCK;
                    }
                    return o.error() != null && o.error().toLowerCase().contains("insufficient") ? Result.NO_FUNDS : Result.FAILED;
                }).thenApply(r -> {
                    if (r == Result.OK) {
                        plugin.getServer().getScheduler().runTask(plugin, () -> plugin.getServer().getPluginManager().callEvent(
                                new DealCompletedEvent(l.owner(), buyer.getUniqueId(), "playershops", total)));
                    }
                    return r;
                });
            });
        }).whenComplete((r, t) -> g.release());
    }

    // ---- deliveries ----

    /** Hands pending items to a player (main thread, after the database read). Items that do not fit stay pending. */
    public CompletableFuture<Integer> collect(Player p) {
        return store.deliveriesOf(p.getUniqueId()).thenCompose(list -> {
            CompletableFuture<Integer> chain = CompletableFuture.completedFuture(0);
            for (ShopStore.Delivery d : list) {
                chain = chain.thenCompose(done -> store.claim(d.id()).thenCompose(won -> {
                    if (!won) {
                        return CompletableFuture.completedFuture(done);
                    }
                    CompletableFuture<Integer> give = new CompletableFuture<>();
                    plugin.getServer().getScheduler().runTask(plugin, () -> {
                        int left = d.amount();
                        if (p.isOnline()) {
                            int max = d.item().getMaxStackSize();
                            while (left > 0) {
                                int n = Math.min(left, max);
                                var rest = p.getInventory().addItem(d.item().asQuantity(n));
                                if (!rest.isEmpty()) {
                                    left = left - n + rest.values().stream().mapToInt(ItemStack::getAmount).sum();
                                    break;
                                }
                                left -= n;
                            }
                        }
                        final int remaining = left;
                        if (remaining > 0) {
                            store.returnDelivery(d.owner(), d.item(), remaining, d.reason()).whenComplete((x, t) -> give.complete(done + d.amount() - remaining));
                        } else {
                            give.complete(done + d.amount());
                        }
                    });
                    return give;
                }));
            }
            return chain;
        });
    }

    public NexusAPI nexus() {
        return nexus;
    }
}
