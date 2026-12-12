package dev.nexus.contracts;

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
class NexusContractsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusEconomy economy;
    private NexusContracts plugin;
    private ContractService svc;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = MockBukkit.load(NexusEconomy.class);
        plugin = MockBukkit.load(NexusContracts.class);
        svc = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(1);
        svc.recover();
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

    private ContractService.Reconciliation rec() {
        try {
            return svc.reconcile();
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private long commission(PlayerMock creator, Material m, int amount, long reward) {
        assertEquals(ContractService.Result.OK, result(svc.create(creator, Contract.Type.COMMISSION, null, null, new ItemStack(m), amount, reward, 7)));
        var list = result(svc.store().activeOf(creator.getUniqueId()));
        return list.get(list.size() - 1).id();
    }

    private int pending(PlayerMock p) {
        return result(svc.store().deliveriesOf(p.getUniqueId())).stream().mapToInt(ContractStore.Delivery::amount).sum();
    }

    // ------------------------------------------------------------------ basics

    @Test
    void creatingEscrowsTheRewardAndFulfillingPaysTheTakerMinusTaxAndDeliversTheItems() {
        PlayerMock creator = join("Alice", 1000);
        PlayerMock taker = join("Bob", 0);
        long id = commission(creator, Material.DIAMOND, 5, 20_000); // 200.00
        assertEquals(800, wallet(creator), 0.001);
        assertTrue(rec().clean(), "escrow holds exactly the open reward");
        assertEquals(20_000, rec().escrowCents());
        assertEquals(ContractService.Result.SELF, result(svc.fulfill(creator, id)));
        assertEquals(ContractService.Result.OK, result(svc.fulfill(taker, id)));
        assertEquals(190, wallet(taker), 0.001, "200 minus 5 % tax");
        assertEquals(5, pending(creator), "the items go to the creator");
        assertTrue(rec().clean(), String.valueOf(rec()));
        assertEquals(0, rec().escrowCents());
        assertEquals(ContractService.Result.NOT_OPEN, result(svc.fulfill(taker, id)), "only once");
        assertEquals(190, wallet(taker), 0.001);
    }

    @Test
    void deliveryContractsGiveTheItemsToTheNamedRecipient() {
        PlayerMock creator = join("Alice", 1000);
        PlayerMock recipient = join("Carol", 0);
        PlayerMock courier = join("Bob", 0);
        assertEquals(ContractService.Result.OK, result(svc.create(creator, Contract.Type.DELIVERY, recipient.getUniqueId(), "Carol", new ItemStack(Material.BREAD), 8, 5_000, 7)));
        long id = result(svc.store().activeOf(creator.getUniqueId())).get(0).id();
        assertEquals(ContractService.Result.OK, result(svc.fulfill(courier, id)));
        assertEquals(8, pending(recipient));
        assertEquals(0, pending(creator));
        assertEquals(47.5, wallet(courier), 0.001);
        assertEquals(ContractService.Result.SELF, result(svc.create(creator, Contract.Type.DELIVERY, creator.getUniqueId(), "Alice", new ItemStack(Material.BREAD), 1, 5_000, 7)));
    }

    @Test
    void cancelAndExpiryRefundInFullAndNeverTwice() {
        PlayerMock creator = join("Alice", 1000);
        PlayerMock other = join("Bob", 0);
        long id = commission(creator, Material.IRON_INGOT, 3, 10_000);
        assertEquals(900, wallet(creator), 0.001);
        assertEquals(ContractService.Result.NOT_YOURS, result(svc.cancel(other.getUniqueId(), false, id)));
        assertEquals(ContractService.Result.OK, result(svc.cancel(creator.getUniqueId(), false, id)));
        assertEquals(1000, wallet(creator), 0.001, "no tax on a refund");
        assertEquals(ContractService.Result.NOT_OPEN, result(svc.cancel(creator.getUniqueId(), false, id)));
        assertEquals(1000, wallet(creator), 0.001);
        long id2 = commission(creator, Material.IRON_INGOT, 3, 10_000);
        assertEquals(0, svc.expireDue(System.currentTimeMillis()));
        assertEquals(1, svc.expireDue(System.currentTimeMillis() + 8 * 86_400_000L));
        assertEquals(1000, wallet(creator), 0.001);
        assertEquals(0, svc.expireDue(System.currentTimeMillis() + 9 * 86_400_000L));
        assertEquals(ContractService.Result.NOT_OPEN, result(svc.fulfill(other, id2)));
        assertTrue(rec().clean(), String.valueOf(rec()));
    }

    @Test
    void refusalsKeepMoneyWhereItIs() {
        PlayerMock poor = join("Alice", 5);
        assertEquals(ContractService.Result.NO_FUNDS, result(svc.create(poor, Contract.Type.COMMISSION, null, null, new ItemStack(Material.STONE), 1, 10_000, 7)));
        assertEquals(5, wallet(poor), 0.001);
        assertEquals(0, result(svc.store().activeOf(poor.getUniqueId())).size(), "the unpaid contract was removed");
        PlayerMock rich = join("Bob", 100000);
        assertEquals(ContractService.Result.REWARD, result(svc.create(rich, Contract.Type.COMMISSION, null, null, new ItemStack(Material.STONE), 1, 1, 7)));
        assertEquals(ContractService.Result.BANNED_ITEM, result(svc.create(rich, Contract.Type.COMMISSION, null, null, new ItemStack(Material.BEDROCK), 1, 10_000, 7)));
        assertEquals(ContractService.Result.INVALID, result(svc.create(rich, Contract.Type.COMMISSION, null, null, new ItemStack(Material.STONE), 0, 10_000, 7)));
        assertEquals(ContractService.Result.SELF, result(svc.create(rich, Contract.Type.BOUNTY, rich.getUniqueId(), "Bob", null, 0, 10_000, 7)));
        assertEquals(100000, wallet(rich), 0.001);
        for (int i = 0; i < svc.settings().maxActive(); i++) {
            assertEquals(ContractService.Result.OK, result(svc.create(rich, Contract.Type.COMMISSION, null, null, new ItemStack(Material.STONE), 1, 1_000, 7)));
        }
        assertEquals(ContractService.Result.LIMIT, result(svc.create(rich, Contract.Type.COMMISSION, null, null, new ItemStack(Material.STONE), 1, 1_000, 7)));
        assertTrue(rec().clean(), String.valueOf(rec()));
    }

    // ------------------------------------------------------------------ bounties

    @Test
    void aBountyPaysTheKillerOnceAndNotTheCreatorOrTheTarget() {
        PlayerMock creator = join("Alice", 1000);
        PlayerMock target = join("Bob", 0);
        PlayerMock killer = join("Carol", 0);
        assertEquals(ContractService.Result.OK, result(svc.create(creator, Contract.Type.BOUNTY, target.getUniqueId(), "Bob", null, 0, 10_000, 7)));
        assertEquals(0, result(svc.bountyKill(creator.getUniqueId(), target.getUniqueId())), "the creator cannot collect their own bounty");
        assertEquals(0, result(svc.bountyKill(target.getUniqueId(), target.getUniqueId())));
        assertEquals(1, result(svc.bountyKill(killer.getUniqueId(), target.getUniqueId())));
        assertEquals(95, wallet(killer), 0.001);
        assertEquals(0, result(svc.bountyKill(killer.getUniqueId(), target.getUniqueId())), "gone");
        assertTrue(rec().clean(), String.valueOf(rec()));
    }

    @Test
    void bountyFarmingOnTheSameVictimIsRateLimited() {
        PlayerMock creator = join("Alice", 1000);
        PlayerMock target = join("Bob", 0);
        PlayerMock killer = join("Carol", 0);
        result(svc.create(creator, Contract.Type.BOUNTY, target.getUniqueId(), "Bob", null, 0, 10_000, 7));
        result(svc.create(creator, Contract.Type.BOUNTY, target.getUniqueId(), "Bob", null, 0, 10_000, 7));
        assertEquals(2, result(svc.bountyKill(killer.getUniqueId(), target.getUniqueId())), "one kill collects everything open");
        result(svc.create(creator, Contract.Type.BOUNTY, target.getUniqueId(), "Bob", null, 0, 10_000, 7));
        assertEquals(0, result(svc.bountyKill(killer.getUniqueId(), target.getUniqueId())), "same killer and victim within the hour");
        assertEquals(1, result(svc.store().openBountiesOn(target.getUniqueId())).size());
    }

    // ------------------------------------------------------------------ concurrency

    @Test
    void manyTakersRaceForOneContractAndExactlyOneWins() throws Exception {
        PlayerMock creator = join("Alice", 1000);
        List<PlayerMock> takers = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            takers.add(join("Taker" + i, 0));
        }
        long id = commission(creator, Material.DIAMOND, 1, 10_000);
        AtomicInteger wins = new AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        for (PlayerMock t : takers) {
            Thread th = new Thread(() -> {
                ContractService.Result r = svc.fulfill(t, id).join();
                if (r == ContractService.Result.OK) {
                    wins.incrementAndGet();
                }
            });
            threads.add(th);
            th.start();
        }
        for (Thread th : threads) {
            th.join();
        }
        settle();
        assertEquals(1, wins.get());
        double total = takers.stream().mapToDouble(this::wallet).sum();
        assertEquals(95, total, 0.001, "paid once, minus tax");
        assertEquals(1, pending(creator) == 1 ? 1 : 0);
        assertTrue(rec().clean(), String.valueOf(rec()));
    }

    @Test
    void manyContractsAtOnceKeepTheBooksClean() throws Exception {
        List<PlayerMock> creators = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            creators.add(join("Maker" + i, 1000));
        }
        List<Thread> threads = new ArrayList<>();
        for (PlayerMock c : creators) {
            Thread th = new Thread(() -> {
                for (int i = 0; i < 5; i++) {
                    ContractService.Result r;
                    do {
                        r = svc.create(c, Contract.Type.COMMISSION, null, null, new ItemStack(Material.STONE), 1, 2_000, 7).join();
                    } while (r == ContractService.Result.BUSY);
                    assertEquals(ContractService.Result.OK, r);
                }
            });
            threads.add(th);
            th.start();
        }
        for (Thread th : threads) {
            th.join();
        }
        settle();
        assertEquals(4 * 5 * 2_000, rec().escrowCents());
        assertTrue(rec().clean(), String.valueOf(rec()));
        double wallets = creators.stream().mapToDouble(this::wallet).sum();
        assertEquals(4 * 1000 - 4 * 5 * 20, wallets, 0.001);
    }

    // ------------------------------------------------------------------ crash recovery

    private void insertOpen(String key, String kind, String data) throws Exception {
        core.database().update("INSERT INTO " + core.database().table("money_journal") + " (scope, jkey, kind, data, state, created_at) VALUES ('contracts', ?, ?, ?, 'OPEN', ?)",
                key, kind, data, System.currentTimeMillis());
    }

    private void pendingRow(PlayerMock creator, String ref, long reward) throws Exception {
        core.database().transaction(c -> {
            svc.store().insertPending(c, ref, Contract.Type.COMMISSION, creator.getUniqueId(), creator.getName(), null, "", new ItemStack(Material.STONE), 2, reward, System.currentTimeMillis(),
                    System.currentTimeMillis() + 86_400_000L);
            return null;
        });
    }

    @Test
    void create_crashedAfterTheEscrowMoved_opensTheContractOnRestart() throws Exception {
        PlayerMock a = join("Alice", 1000);
        String key = "contracts:crashcreate00000000001";
        pendingRow(a, "refA", 10_000);
        assertTrue(core.ledger().apply(key, "contract escrow", List.of(new Leg(a.getUniqueId(), -100.0), new Leg(ContractService.ESCROW, 100.0))).ok());
        core.ledger().sync();
        insertOpen(key, "create", "refA|" + a.getUniqueId() + "|10000");
        assertFalse(rec().clean());
        assertEquals(1, svc.recover());
        assertEquals(1, result(svc.store().activeOf(a.getUniqueId())).size());
        assertEquals(1, result(svc.store().open(10)).size(), "now open for takers");
        assertTrue(rec().clean(), String.valueOf(rec()));
        assertEquals(900, wallet(a), 0.001);
    }

    @Test
    void create_crashedBeforeTheEscrowMoved_dropsTheContract() throws Exception {
        PlayerMock a = join("Alice", 1000);
        pendingRow(a, "refB", 10_000);
        insertOpen("contracts:crashcreate00000000002", "create", "refB|" + a.getUniqueId() + "|10000");
        assertEquals(1, svc.recover());
        assertEquals(0, result(svc.store().activeOf(a.getUniqueId())).size());
        assertEquals(1000, wallet(a), 0.001);
        assertTrue(rec().clean(), String.valueOf(rec()));
    }

    @Test
    void payout_crashedAfterTheMoneyMoved_deliversTheItemsOnRestart() throws Exception {
        PlayerMock creator = join("Alice", 1000);
        PlayerMock taker = join("Bob", 0);
        long id = commission(creator, Material.DIAMOND, 4, 10_000);
        var ct = result(svc.store().contract(id)).orElseThrow();
        // prepare ran (state DONE), the money moved, the commit never ran
        core.database().transaction(c -> svc.store().transition(c, ct.ref(), Contract.State.OPEN, Contract.State.DONE, taker.getUniqueId()));
        String key = "contracts:crashpay0000000000001";
        assertTrue(core.ledger().apply(key, "contract payout", List.of(new Leg(ContractService.ESCROW, -100.0), new Leg(taker.getUniqueId(), 95.0))).ok());
        core.ledger().sync();
        insertOpen(key, "pay", new ContractService.Pay(ct.ref(), taker.getUniqueId(), 10_000, 500, Contract.State.OPEN, Contract.State.DONE).format());
        assertEquals(1, svc.recover());
        assertEquals(4, pending(creator));
        assertEquals(95, wallet(taker), 0.001);
        assertTrue(rec().clean(), String.valueOf(rec()));
        assertEquals(0, svc.recover(), "once only");
    }

    @Test
    void payout_crashedBeforeTheMoneyMoved_reopensTheContract() throws Exception {
        PlayerMock creator = join("Alice", 1000);
        PlayerMock taker = join("Bob", 0);
        long id = commission(creator, Material.DIAMOND, 4, 10_000);
        var ct = result(svc.store().contract(id)).orElseThrow();
        core.database().transaction(c -> svc.store().transition(c, ct.ref(), Contract.State.OPEN, Contract.State.DONE, taker.getUniqueId()));
        insertOpen("contracts:crashpay0000000000002", "pay", new ContractService.Pay(ct.ref(), taker.getUniqueId(), 10_000, 500, Contract.State.OPEN, Contract.State.DONE).format());
        assertEquals(1, svc.recover());
        assertEquals(Contract.State.OPEN, result(svc.store().contract(id)).orElseThrow().state());
        assertEquals(0, wallet(taker), 0.001);
        assertEquals(0, pending(creator));
        assertTrue(rec().clean(), String.valueOf(rec()));
        assertEquals(ContractService.Result.OK, result(svc.fulfill(taker, id)), "still takeable");
    }

    @Test
    void commandsAndBoardOpen() {
        PlayerMock a = join("Alice", 1000);
        a.getInventory().setItemInMainHand(new ItemStack(Material.EMERALD, 3));
        server.dispatchCommand(a, "contract commission 3 50");
        for (int i = 0; i < 40 && result(svc.store().activeOf(a.getUniqueId())).isEmpty(); i++) {
            server.getScheduler().performTicks(2);
            try {
                Thread.sleep(10);
            } catch (InterruptedException ignored) {
            }
        }
        assertEquals(1, result(svc.store().activeOf(a.getUniqueId())).size());
        assertEquals(950, wallet(a), 0.001);
        server.dispatchCommand(a, "contract");
        settle();
        server.dispatchCommand(a, "contract mine");
        server.dispatchCommand(a, "contract reconcile");
        settle();
    }
}
