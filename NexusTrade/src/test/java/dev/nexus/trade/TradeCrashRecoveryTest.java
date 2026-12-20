package dev.nexus.trade;

import dev.nexus.core.NexusCore;
import dev.nexus.core.ledger.LedgerService;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Kills the server at every step of a trade and checks what the next start makes of it. A "kill" is an Error thrown from the
 * settler's step hook; the "disk" is modelled by restoring each inventory to what the last player-data save contained.
 */
class TradeCrashRecoveryTest {

    /** Thrown from the step hook. An Error, so no catch (RuntimeException) in the code under test can swallow it. */
    static final class Killed extends Error {
        Killed(String step) {
            super("killed at " + step);
        }
    }

    /** A ledger that remembers its keys, like NexusEconomy's, so the money journal can tell what was stored. */
    static final class KeyedLedger implements LedgerService {
        final TestEconomy eco;
        final Set<String> keys = new HashSet<>();

        KeyedLedger(TestEconomy eco) {
            this.eco = eco;
        }

        @Override
        public synchronized Result apply(String key, String reason, List<Leg> legs) {
            for (Leg l : legs) {
                if (l.amount() < 0 && eco.balances.getOrDefault(l.account(), 0.0) + 1e-9 < -l.amount()) {
                    return Result.failure("Insufficient funds");
                }
            }
            for (Leg l : legs) {
                if (l.amount() > 0 && l.account().equals(eco.failDepositsFor)) {
                    return Result.failure("Deposit refused");
                }
            }
            for (Leg l : legs) {
                eco.balances.merge(l.account(), l.amount(), Double::sum);
            }
            if (key != null) {
                keys.add(key);
            }
            return Result.success();
        }

        @Override
        public synchronized Boolean applied(String key) {
            return keys.contains(key);
        }

        @Override
        public boolean atomic() {
            return true;
        }

        @Override
        public String name() {
            return "test";
        }
    }

    static final List<String> START_STEPS = List.of("inserted", "money-held", "items-taken", "saved", "escrowed", "decided",
            "money-settled", "delivering", "given", "delivery-saved", "delivered", "done");
    static final List<String> RECOVERY_STEPS = List.of("none", "money-settled", "delivering", "given", "delivery-saved", "delivered");

    static Stream<org.junit.jupiter.params.provider.Arguments> crashes() {
        return START_STEPS.stream().flatMap(a -> RECOVERY_STEPS.stream().map(b -> org.junit.jupiter.params.provider.Arguments.of(a, b)));
    }

    private ServerMock server;
    private NexusCore core;
    private NexusTrade plugin;
    private TestEconomy economy;
    private KeyedLedger ledger;
    private final AtomicLong clock = new AtomicLong(System.currentTimeMillis());
    private TradeSettler settler;
    private PlayerMock alice;
    private PlayerMock bob;
    private ItemStack[] aliceDisk;
    private ItemStack[] bobDisk;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        ledger = new KeyedLedger(economy);
        ((dev.nexus.core.ledger.Ledgers) core.ledger()).setProvider(ledger);
        plugin = MockBukkit.load(NexusTrade.class);
        alice = server.addPlayer("Alice");
        bob = server.addPlayer("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 64));
        bob.getInventory().setItem(1, new ItemStack(Material.EMERALD, 8));
        economy.balances.put(alice.getUniqueId(), 100.0);
        economy.balances.put(bob.getUniqueId(), 100.0);
        settler = newSettler();
        aliceDisk = alice.getInventory().getContents().clone();
        bobDisk = bob.getInventory().getContents().clone();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    /** A "server start": a settler with a new node id over the same database, saving into the fake disk. */
    private TradeSettler newSettler() {
        try {
            TradeSettler s = new TradeSettler(plugin, plugin.nexus(), new TradeEscrowStore(core.database(), clock::get), plugin.trade().repository());
            s.saver = p -> {
                if (p.getUniqueId().equals(alice.getUniqueId())) {
                    aliceDisk = cloneAll(p.getInventory().getContents());
                } else {
                    bobDisk = cloneAll(p.getInventory().getContents());
                }
            };
            s.register();
            return s;
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static ItemStack[] cloneAll(ItemStack[] in) {
        ItemStack[] out = new ItemStack[in.length];
        for (int i = 0; i < in.length; i++) {
            out[i] = in[i] == null ? null : in[i].clone();
        }
        return out;
    }

    /** What a restart does to the world: everything not saved is gone, and the old process's leases run out. */
    private void powerCut() {
        alice.getInventory().setContents(cloneAll(aliceDisk));
        bob.getInventory().setContents(cloneAll(bobDisk));
        clock.addAndGet(120_000L);
    }

    private static void killAt(TradeSettler s, String step) {
        s.hook = reached -> {
            if (reached.equals(step)) {
                throw new Killed(step);
            }
        };
    }

    private TradeSide sideOf(PlayerMock p, int slot, int amount, double money) {
        TradeSide side = new TradeSide(p.getUniqueId(), p.getName());
        ItemStack stack = p.getInventory().getItem(slot).clone();
        stack.setAmount(amount);
        side.items().put(slot, stack);
        side.money(money);
        return side;
    }

    private void runTrade(TradeSettler s) throws Exception {
        TradeSide sa = sideOf(alice, 0, 10, 25.0);
        TradeSide sb = sideOf(bob, 1, 3, 10.0);
        s.start(alice, bob, sa, sb, 25.0, 10.0, 9.0, 22.5);
    }

    private static int count(PlayerMock p, Material type) {
        int n = 0;
        for (ItemStack s : p.getInventory().getContents()) {
            if (s != null && s.getType() == type) {
                n += s.getAmount();
            }
        }
        return n;
    }

    private int tradeLogRows() throws Exception {
        return plugin.trade().repository().count().get();
    }

    /** Nothing lost or made up: the trade went through for both, or for neither, and the escrow is empty. */
    private void assertConsistentEnd() throws Exception {
        boolean completed = count(alice, Material.EMERALD) == 3;
        if (completed) {
            assertEquals(54, count(alice, Material.DIAMOND));
            assertEquals(10, count(bob, Material.DIAMOND));
            assertEquals(0, count(bob, Material.EMERALD) - 5, "bob keeps 5 of his 8 emeralds");
            assertEquals(84.0, economy.getBalance(alice), 1e-9);
            assertEquals(112.5, economy.getBalance(bob), 1e-9);
        } else {
            assertEquals(64, count(alice, Material.DIAMOND));
            assertEquals(0, count(bob, Material.DIAMOND));
            assertEquals(0, count(alice, Material.EMERALD));
            assertEquals(8, count(bob, Material.EMERALD));
            assertEquals(100.0, economy.getBalance(alice), 1e-9);
            assertEquals(100.0, economy.getBalance(bob), 1e-9);
        }
        assertEquals(0.0, economy.getBalance(Bukkit.getOfflinePlayer(TradeSettler.ESCROW)), 1e-9, "escrow account is empty");
        assertEquals(0, settler.unfinishedCount(), "no trade is left open");
        assertTrue(plugin.nexus().journal().open(TradeSettler.SCOPE).isEmpty(), "no money intent is left open");
        assertEquals(completed ? 1 : 0, tradeLogRows(), "logged exactly when it completed");
    }

    @Test
    void anUninterruptedTradeCompletes() throws Exception {
        runTrade(settler);
        assertTrue(count(alice, Material.EMERALD) == 3 && count(bob, Material.DIAMOND) == 10);
        assertConsistentEnd();
        assertEquals(0, settler.recoverAll(), "nothing left to recover");
    }

    @ParameterizedTest(name = "killed at {0}, then again at {1} during recovery")
    @MethodSource("crashes")
    void everyCrashPointEndsConsistent(String first, String second) throws Exception {
        killAt(settler, first);
        try {
            runTrade(settler);
        } catch (Killed expected) {
            // the process is gone
        }
        powerCut();
        TradeSettler restarted = newSettler();
        if (!second.equals("none")) {
            killAt(restarted, second);
            try {
                restarted.recoverAll();
            } catch (Killed expected) {
                // killed again while recovering
            }
            powerCut();
            restarted = newSettler();
        }
        restarted.recoverAll();
        settler = restarted;
        assertConsistentEnd();
        assertEquals(0, restarted.recoverAll(), "a finished trade is never touched again");
        assertConsistentEnd();
    }

    @Test
    void twoServersRecoveringTheSameTradeRefundItOnce() throws Exception {
        killAt(settler, "decided");
        try {
            runTrade(settler);
        } catch (Killed expected) {
            // gone
        }
        powerCut();
        TradeSettler one = newSettler();
        TradeSettler two = newSettler();
        one.recoverAll();
        two.recoverAll();
        settler = two;
        assertConsistentEnd();
        assertTrue(ledger.keys.stream().filter(k -> k.startsWith("trade:")).count() <= 2, "one hold and one settlement, no repeat");
    }

    @Test
    void aLiveTradeOfAnotherServerIsNotTouchedByRecovery() throws Exception {
        killAt(settler, "money-held");
        try {
            runTrade(settler);
        } catch (Killed expected) {
            // gone, but its lease has not run out yet
        }
        TradeSettler other = newSettler();
        assertEquals(0, other.recoverAll(), "the first server may still be working on it");
        assertEquals(1, other.unfinishedCount());
        powerCut();
        assertEquals(1, other.recoverAll());
        settler = other;
        assertConsistentEnd();
    }

    @Test
    void itemsWaitForAnOfflinePlayerAndArriveOnceWhenTheyJoin() throws Exception {
        killAt(settler, "decided");
        try {
            runTrade(settler);
        } catch (Killed expected) {
            // gone
        }
        powerCut();
        alice.disconnect();
        TradeSettler restarted = newSettler();
        restarted.recoverAll();
        settler = restarted;
        assertEquals(1, restarted.unfinishedCount(), "Alice's items cannot be returned while she is offline");
        PlayerMock again = new PlayerMock(server, "Alice", alice.getUniqueId());
        server.addPlayer(again);
        again.getInventory().setContents(cloneAll(aliceDisk));
        alice = again;
        assertEquals(1, restarted.recoverFor(alice.getUniqueId()));
        assertEquals(0, restarted.recoverFor(alice.getUniqueId()), "second join does nothing");
        assertConsistentEnd();
    }

    @Test
    void aFullInventoryDoesNotDropItemsItWaits() throws Exception {
        killAt(settler, "decided"); // the trade is decided to complete; delivery has not started
        try {
            runTrade(settler);
        } catch (Killed expected) {
            // gone
        }
        powerCut();
        // Bob filled every free slot between joining and the recovery pass
        for (int i = 0; i < 36; i++) {
            if (bob.getInventory().getItem(i) == null) {
                bob.getInventory().setItem(i, new ItemStack(Material.COBBLESTONE, 64));
            }
        }
        TradeSettler restarted = newSettler();
        restarted.recoverAll();
        settler = restarted;
        assertEquals(1, restarted.unfinishedCount(), "Alice's 10 diamonds wait for room in Bob's inventory");
        assertEquals(0, count(bob, Material.DIAMOND));
        assertTrue(Bukkit.getWorld("world").getEntitiesByClass(org.bukkit.entity.Item.class).isEmpty(), "nothing was dropped on the floor");
        bob.getInventory().setItem(7, null);
        restarted.recoverAll();
        assertEquals(10, count(bob, Material.DIAMOND), "delivered once");
        assertEquals(0, restarted.unfinishedCount());
        restarted.recoverAll();
        assertEquals(10, count(bob, Material.DIAMOND), "and not again");
    }

    @Test
    void failedPayoutRefundsInsteadOfLosingMoney() throws Exception {
        economy.failDepositsFor = alice.getUniqueId();
        runTrade(settler);
        assertEquals(1, settler.unfinishedCount(), "the refund is refused too, the money stays in escrow");
        assertEquals(64, count(alice, Material.DIAMOND), "items are back right away");
        assertEquals(35.0, economy.getBalance(Bukkit.getOfflinePlayer(TradeSettler.ESCROW)), 1e-9, "no money vanished");
        economy.failDepositsFor = null;
        clock.addAndGet(120_000L);
        settler.recoverAll();
        assertConsistentEnd();
    }
}
