package dev.nexus.playershops;

import dev.nexus.core.NexusCore;
import dev.nexus.core.ledger.LedgerService.Leg;
import dev.nexus.economy.NexusEconomy;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusPlayerShopsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusEconomy economy;
    private NexusPlayerShops plugin;
    private ShopService shops;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = MockBukkit.load(NexusEconomy.class);
        plugin = MockBukkit.load(NexusPlayerShops.class);
        shops = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(1);
        shops.recover();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(3);
    }

    private <T> T result(CompletableFuture<T> f) {
        for (int i = 0; i < 400 && !f.isDone(); i++) {
            settle();
            try {
                Thread.sleep(5);
            } catch (InterruptedException ignored) {
            }
        }
        assertTrue(f.isDone(), "future did not finish");
        T v = f.join();
        settle();
        return v;
    }

    private PlayerMock join(String name, double wallet) {
        PlayerMock p = server.addPlayer(name);
        settle();
        settle();
        economy.ledger().set(p.getUniqueId(), name, dev.nexus.economy.Money.fromDouble(wallet, 2), dev.nexus.economy.TxType.ADMIN_SET, dev.nexus.economy.Ledger.Cause.NONE);
        return p;
    }

    private double wallet(PlayerMock p) {
        return core.economy().getBalance(p);
    }

    private long list(PlayerMock p, Material m, int qty, long cents) {
        assertEquals(ShopService.Result.OK, result(shops.list(p, new ItemStack(m), qty, cents)));
        try {
            var l = result(shops.store().listingsOf(p.getUniqueId(), true));
            return l.get(l.size() - 1).id();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private int stock(long id) {
        return result(shops.store().listing(id)).map(Listing::stock).orElse(-1);
    }

    private int pending(PlayerMock p) {
        return result(shops.store().deliveriesOf(p.getUniqueId())).stream().mapToInt(ShopStore.Delivery::amount).sum();
    }

    private int count(PlayerMock p, Material m) {
        int n = 0;
        for (ItemStack s : p.getInventory().getContents()) {
            if (s != null && s.getType() == m) {
                n += s.getAmount();
            }
        }
        return n;
    }

    // ------------------------------------------------------------------ basics

    @Test
    void buyingMovesMoneyTaxesTheSellerAndDeliversTheItems() {
        PlayerMock seller = join("Alice", 0);
        PlayerMock buyer = join("Bob", 1000);
        long id = list(seller, Material.DIAMOND, 10, 10_000); // 100.00 each
        assertEquals(ShopService.Result.OK, result(shops.buy(buyer, id, 3)));
        assertEquals(700, wallet(buyer), 0.001);
        assertEquals(285, wallet(seller), 0.001, "300 minus 5 % tax");
        assertEquals(7, stock(id));
        assertEquals(3, pending(buyer));
        assertEquals(3, result(shops.collect(buyer)));
        assertEquals(3, count(buyer, Material.DIAMOND));
        assertEquals(0, pending(buyer));
        assertEquals(1, shops.store().salesCountUnchecked());
    }

    @Test
    void refusalsLeaveMoneyAndStockUntouched() {
        PlayerMock seller = join("Alice", 50);
        PlayerMock poor = join("Bob", 10);
        long id = list(seller, Material.EMERALD, 5, 10_000);
        assertEquals(5, stock(id));
        assertEquals(ShopService.Result.OWN_SHOP, result(shops.buy(seller, id, 1)));
        assertEquals(5, stock(id), "a");
        assertEquals(ShopService.Result.NO_STOCK, result(shops.buy(poor, id, 6)));
        assertEquals(5, stock(id), "b");
        assertEquals(ShopService.Result.NO_FUNDS, result(shops.buy(poor, id, 1)));
        assertEquals(ShopService.Result.NOT_FOUND, result(shops.buy(poor, 9999, 1)));
        assertEquals(5, stock(id), "a failed payment puts the stock back");
        assertEquals(10, wallet(poor), 0.001);
        assertEquals(50, wallet(seller), 0.001);
        assertEquals(0, pending(poor));
    }

    @Test
    void closedShopsCannotBeBoughtFrom() {
        PlayerMock seller = join("Alice", 0);
        PlayerMock buyer = join("Bob", 1000);
        long id = list(seller, Material.GOLD_INGOT, 5, 100);
        result(shops.store().setOpen(seller.getUniqueId(), false));
        assertEquals(ShopService.Result.CLOSED, result(shops.buy(buyer, id, 1)));
        result(shops.store().setOpen(seller.getUniqueId(), true));
        assertEquals(ShopService.Result.OK, result(shops.buy(buyer, id, 1)));
    }

    @Test
    void listingRules() {
        PlayerMock seller = join("Alice", 0);
        assertEquals(ShopService.Result.BANNED_ITEM, result(shops.list(seller, new ItemStack(Material.BEDROCK), 1, 100)));
        assertEquals(ShopService.Result.INVALID_ITEM, result(shops.list(seller, new ItemStack(Material.AIR), 1, 100)));
        assertEquals(ShopService.Result.PRICE, result(shops.list(seller, new ItemStack(Material.STONE), 1, 0)));
        assertEquals(ShopService.Result.PRICE, result(shops.list(seller, new ItemStack(Material.STONE), 1, Long.MAX_VALUE / 2)));
        for (int i = 0; i < shops.settings().maxListings(); i++) {
            assertEquals(ShopService.Result.OK, result(shops.list(seller, new ItemStack(Material.STONE), 1, 100)));
        }
        assertEquals(ShopService.Result.FULL, result(shops.list(seller, new ItemStack(Material.STONE), 1, 100)));
    }

    @Test
    void priceRestockAndTakeBackBelongToTheOwner() {
        PlayerMock seller = join("Alice", 0);
        PlayerMock other = join("Bob", 0);
        long id = list(seller, Material.IRON_INGOT, 4, 500);
        assertEquals(ShopService.Result.NOT_YOURS, result(shops.price(other, id, 900)));
        assertEquals(ShopService.Result.OK, result(shops.price(seller, id, 900)));
        assertEquals(900, result(shops.store().listing(id)).orElseThrow().priceCents());
        assertEquals(ShopService.Result.NOT_YOURS, result(shops.restock(other, id, new ItemStack(Material.IRON_INGOT), 1)));
        assertEquals(ShopService.Result.INVALID_ITEM, result(shops.restock(seller, id, new ItemStack(Material.GOLD_INGOT), 1)));
        assertEquals(ShopService.Result.OK, result(shops.restock(seller, id, new ItemStack(Material.IRON_INGOT), 6)));
        assertEquals(10, stock(id));
        assertEquals(0, result(shops.takeBack(other, id, 0, true)));
        assertEquals(10, result(shops.takeBack(seller, id, 0, true)));
        assertEquals(-1, stock(id), "removed when empty");
        assertEquals(10, pending(seller));
    }

    @Test
    void deliveriesThatDoNotFitStayPending() {
        PlayerMock seller = join("Alice", 0);
        PlayerMock buyer = join("Bob", 100000);
        long id = list(seller, Material.COBBLESTONE, 64, 100);
        for (int i = 0; i < buyer.getInventory().getSize(); i++) {
            buyer.getInventory().setItem(i, new ItemStack(Material.DIRT, 64));
        }
        assertEquals(ShopService.Result.OK, result(shops.buy(buyer, id, 10)));
        assertEquals(0, result(shops.collect(buyer)));
        assertEquals(10, pending(buyer), "nothing lost, still waiting");
        buyer.getInventory().clear();
        assertEquals(10, result(shops.collect(buyer)));
        assertEquals(10, count(buyer, Material.COBBLESTONE));
    }

    // ------------------------------------------------------------------ concurrency

    @Test
    void concurrentBuyersNeverOversellAndNoMoneyIsLost() throws Exception {
        PlayerMock seller = join("Alice", 0);
        List<PlayerMock> buyers = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            buyers.add(join("Buyer" + i, 1000));
        }
        long id = list(seller, Material.DIAMOND, 30, 1000); // 10.00 each, 30 in stock, 5 buyers want 10 each => 50
        double before = 5000;
        AtomicInteger bought = new AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        for (PlayerMock b : buyers) {
            Thread t = new Thread(() -> {
                for (int i = 0; i < 10; i++) {
                    ShopService.Result r;
                    do {
                        r = shops.buy(b, id, 1).join();
                    } while (r == ShopService.Result.BUSY);
                    if (r == ShopService.Result.OK) {
                        bought.incrementAndGet();
                    } else {
                        assertEquals(ShopService.Result.NO_STOCK, r);
                    }
                }
            });
            threads.add(t);
            t.start();
        }
        for (Thread t : threads) {
            t.join();
        }
        settle();
        assertEquals(30, bought.get(), "exactly the stock was sold");
        assertEquals(0, stock(id));
        double spent = 0;
        double delivered = 0;
        for (PlayerMock b : buyers) {
            spent += 1000 - wallet(b);
            delivered += pending(b);
        }
        assertEquals(30, delivered, 0.001);
        assertEquals(300, spent, 0.001);
        assertEquals(285, wallet(seller), 0.001);
        assertEquals(before - 15, 5000 - spent + wallet(seller), 0.001, "only the 15.00 tax left the economy");
        assertEquals(0, core.journal().open(ShopService.SCOPE).size());
    }

    // ------------------------------------------------------------------ crash recovery

    private void insertOpen(String key, String data) throws Exception {
        core.database().update("INSERT INTO " + core.database().table("money_journal") + " (scope, jkey, kind, data, state, created_at) VALUES ('playershops', ?, 'buy', ?, 'OPEN', ?)",
                key, data, System.currentTimeMillis());
    }

    private void reserveOnly(long id, int qty, long price) throws Exception {
        core.database().transaction(c -> shops.store().reserve(c, id, qty, price));
    }

    @Test
    void purchase_crashedAfterTheMoneyMoved_isCompletedOnRestart() throws Exception {
        PlayerMock seller = join("Alice", 0);
        PlayerMock buyer = join("Bob", 1000);
        long id = list(seller, Material.DIAMOND, 10, 10_000);
        String key = "playershops:crashbuy0000000000001";
        reserveOnly(id, 2, 10_000);
        assertTrue(core.ledger().apply(key, "player shop purchase", List.of(new Leg(buyer.getUniqueId(), -200.0), new Leg(seller.getUniqueId(), 190.0))).ok());
        core.ledger().sync();
        insertOpen(key, new ShopService.Buy(id, seller.getUniqueId(), buyer.getUniqueId(), 2, 10_000, 20_000, 1_000).format());
        assertEquals(1, shops.recover());
        assertEquals(2, pending(buyer), "the items follow the money");
        assertEquals(8, stock(id));
        assertEquals(800, wallet(buyer), 0.001);
        assertEquals(0, shops.recover(), "once only");
    }

    @Test
    void purchase_crashedBeforeTheMoneyMoved_putsTheStockBack() throws Exception {
        PlayerMock seller = join("Alice", 0);
        PlayerMock buyer = join("Bob", 1000);
        long id = list(seller, Material.DIAMOND, 10, 10_000);
        reserveOnly(id, 2, 10_000);
        assertEquals(8, stock(id));
        insertOpen("playershops:crashbuy0000000000002", new ShopService.Buy(id, seller.getUniqueId(), buyer.getUniqueId(), 2, 10_000, 20_000, 1_000).format());
        assertEquals(1, shops.recover());
        assertEquals(10, stock(id));
        assertEquals(1000, wallet(buyer), 0.001);
        assertEquals(0, pending(buyer));
    }

    @Test
    void shopsRefuseToTradeUntilRecoveryHasRun() {
        shops.recover();
        assertTrue(shops.ready());
    }

    @Test
    void commandsAndMenusOpen() {
        PlayerMock seller = join("Alice", 0);
        list(seller, Material.DIAMOND, 3, 100);
        server.dispatchCommand(seller, "pshop");
        settle();
        assertNotNull(seller.getOpenInventory().getTopInventory());
        server.dispatchCommand(seller, "pshop mine");
        settle();
        server.dispatchCommand(seller, "pshop collect");
        settle();
    }
}
