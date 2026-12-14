package dev.nexus.claims;

import dev.nexus.core.NexusCore;
import dev.nexus.core.ledger.LedgerService;
import org.bukkit.Location;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** Purchases, refunds and claim-block sales when the process dies between the claim rows and the money. */
class ClaimMoneyRecoveryTest {

    /** Thrown by the ledger to stand for the process dying; an Error, because Ledgers turns a RuntimeException into a plain failure. */
    static final class Died extends Error {
        Died(String m) {
            super(m);
        }
    }

    /** A ledger with keys, like NexusEconomy's, that can "die" before or after it applies a move. */
    static final class CrashingLedger implements LedgerService {
        final TestEconomy eco;
        final Set<String> keys = new HashSet<>();
        boolean dieBeforeApply;
        boolean dieAfterApply;

        CrashingLedger(TestEconomy eco) {
            this.eco = eco;
        }

        @Override
        public synchronized Result apply(String key, String reason, List<Leg> legs) {
            if (dieBeforeApply) {
                throw new Died("process died before the money moved");
            }
            for (Leg l : legs) {
                if (l.amount() < 0 && eco.balances.getOrDefault(l.account(), 0.0) + 1e-9 < -l.amount()) {
                    return Result.failure("Insufficient funds");
                }
            }
            for (Leg l : legs) {
                eco.balances.merge(l.account(), l.amount(), Double::sum);
            }
            keys.add(key);
            if (dieAfterApply) {
                throw new Died("process died after the money moved");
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

    private ServerMock server;
    private NexusCore core;
    private NexusClaims plugin;
    private TestEconomy economy;
    private CrashingLedger ledger;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        ledger = new CrashingLedger(economy);
        ((dev.nexus.core.ledger.Ledgers) core.ledger()).setProvider(ledger);
        plugin = MockBukkit.load(NexusClaims.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        plugin.settingsFile().set("claims.cost-per-chunk", 100.0);
        plugin.settingsFile().set("claims.refund-percent", 50.0);
        plugin.settingsFile().save();
        plugin.reload();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    private PlayerMock join(String name, double money) throws Exception {
        PlayerMock p = server.addPlayer(name);
        settle();
        economy.balances.put(p.getUniqueId(), money);
        return p;
    }

    private void stand(PlayerMock p, int cx, int cz) {
        p.teleport(new Location(server.getWorld("world"), (cx << 4) + 8, 64, (cz << 4) + 8));
    }

    private int storedChunks() throws Exception {
        return core.database().select("SELECT COUNT(*) FROM " + core.database().table("claim_chunks"), rs -> rs.getInt(1)).get(0);
    }

    private String txState(String kind) throws Exception {
        return core.database().select("SELECT state FROM " + core.database().table("claim_transactions") + " WHERE kind = ? ORDER BY created_at DESC",
                rs -> rs.getString(1), kind).stream().findFirst().orElse("none");
    }

    private int boughtBlocks(UUID id) throws Exception {
        return core.database().select("SELECT bought_chunks FROM " + core.database().table("claim_players") + " WHERE uuid = ?", rs -> rs.getInt(1), id)
                .stream().findFirst().orElse(0);
    }

    private void restart() throws Exception {
        plugin.claims().money().recover();
        if (plugin.claims().money().stale()) {
            plugin.claims().loadAll();
            plugin.claims().money().fresh();
        }
    }

    @Test
    void aPaidClaimIsStoredWithADurableTransactionId() throws Exception {
        PlayerMock alice = join("Alice", 250);
        stand(alice, 0, 0);
        assertEquals(ClaimResult.CLAIMED, plugin.claims().claim(alice, ChunkPos.of(alice.getLocation())));
        assertEquals(150.0, economy.getBalance(alice), 1e-9);
        assertEquals(1, storedChunks());
        assertEquals("DONE", txState("PURCHASE"));
        assertTrue(plugin.nexus().journal().open(ClaimMoney.SCOPE).isEmpty());
    }

    @Test
    void notEnoughMoneyLeavesNothingBehind() throws Exception {
        PlayerMock alice = join("Alice", 50);
        stand(alice, 0, 0);
        assertEquals(ClaimResult.NOT_ENOUGH_MONEY, plugin.claims().claim(alice, ChunkPos.of(alice.getLocation())));
        assertEquals(0, storedChunks());
        assertNull(plugin.claims().claimAt(new ChunkPos("world", 0, 0)));
        assertEquals(50.0, economy.getBalance(alice), 1e-9);
    }

    @Test
    void crashBeforeTheMoneyMovedCancelsThePurchase() throws Exception {
        PlayerMock alice = join("Alice", 250);
        stand(alice, 0, 0);
        ledger.dieBeforeApply = true;
        assertThrows(Died.class, () -> plugin.claims().claim(alice, ChunkPos.of(alice.getLocation())));
        assertEquals(1, storedChunks(), "the rows were written with the intent");
        ledger.dieBeforeApply = false;
        restart();
        assertEquals(0, storedChunks(), "no payment, so no chunk");
        assertEquals("CANCELLED", txState("PURCHASE"));
        assertEquals(250.0, economy.getBalance(alice), 1e-9);
        assertTrue(plugin.claims().claimsOf(alice.getUniqueId()).isEmpty());
    }

    @Test
    void crashAfterTheMoneyMovedKeepsTheChunkAndChargesOnce() throws Exception {
        PlayerMock alice = join("Alice", 250);
        stand(alice, 0, 0);
        ledger.dieAfterApply = true;
        assertThrows(Died.class, () -> plugin.claims().claim(alice, ChunkPos.of(alice.getLocation())));
        ledger.dieAfterApply = false;
        restart();
        assertEquals(1, storedChunks());
        assertEquals("DONE", txState("PURCHASE"));
        assertEquals(150.0, economy.getBalance(alice), 1e-9, "charged exactly once");
        restart();
        assertEquals(150.0, economy.getBalance(alice), 1e-9, "recovery is not repeated");
    }

    private int transactions(String kind) throws Exception {
        return core.database().select("SELECT COUNT(*) FROM " + core.database().table("claim_transactions") + " WHERE kind = ?", rs -> rs.getInt(1), kind).get(0);
    }

    private Claim paidClaim(PlayerMock alice) {
        stand(alice, 0, 0);
        assertEquals(ClaimResult.CLAIMED, plugin.claims().claim(alice, ChunkPos.of(alice.getLocation())));
        return plugin.claims().claimAt(new ChunkPos("world", 0, 0));
    }

    @Test
    void anAreaPurchaseIsOneTransaction() throws Exception {
        PlayerMock alice = join("Alice", 350);
        stand(alice, 0, 0);
        List<ChunkPos> area = List.of(new ChunkPos("world", 0, 0), new ChunkPos("world", 1, 0), new ChunkPos("world", 0, 1));
        var check = plugin.claims().claimArea(alice, area);
        assertNull(check.problem());
        assertEquals(3, storedChunks());
        assertEquals(1, transactions("PURCHASE"), "one durable id for the whole area");
        assertEquals(50.0, economy.getBalance(alice), 1e-9);
    }

    @Test
    void anAreaThatCannotBePaidIsNotStored() throws Exception {
        PlayerMock alice = join("Alice", 250);
        stand(alice, 0, 0);
        List<ChunkPos> area = List.of(new ChunkPos("world", 0, 0), new ChunkPos("world", 1, 0), new ChunkPos("world", 0, 1));
        assertEquals(ClaimResult.NOT_ENOUGH_MONEY, plugin.claims().claimArea(alice, area).problem());
        assertEquals(0, storedChunks());
        assertEquals(250.0, economy.getBalance(alice), 1e-9);
    }

    @Test
    void aRefundIsPaidOnceEvenWhenAskedTwice() throws Exception {
        PlayerMock alice = join("Alice", 250);
        Claim claim = paidClaim(alice);
        List<ChunkPos> chunks = List.of(new ChunkPos("world", 0, 0));
        assertEquals(ClaimMoney.Refund.PAID, plugin.claims().money().refund(alice.getUniqueId(), 50.0, claim, chunks));
        assertEquals(ClaimMoney.Refund.NOTHING_TO_PAY, plugin.claims().money().refund(alice.getUniqueId(), 50.0, claim, chunks));
        assertEquals(200.0, economy.getBalance(alice), 1e-9);
        assertEquals(0, storedChunks());
        assertEquals("DONE", txState("REFUND"));
    }

    @Test
    void unclaimingRefundsThroughTheJournal() throws Exception {
        PlayerMock alice = join("Alice", 250);
        paidClaim(alice);
        assertEquals(ClaimResult.DELETED, plugin.claims().unclaim(alice, new ChunkPos("world", 0, 0)));
        settle();
        assertEquals(200.0, economy.getBalance(alice), 1e-9);
        assertEquals(0, storedChunks());
        assertEquals("DONE", txState("REFUND"));
    }

    @Test
    void crashBeforeTheRefundMovedPutsTheChunkBackInsteadOfLosingIt() throws Exception {
        PlayerMock alice = join("Alice", 250);
        paidClaim(alice);
        ledger.dieBeforeApply = true;
        assertThrows(Died.class, () -> plugin.claims().unclaim(alice, new ChunkPos("world", 0, 0)));
        assertEquals(0, storedChunks(), "the chunk row was deleted with the intent");
        ledger.dieBeforeApply = false;
        restart();
        assertEquals(1, storedChunks(), "no refund was paid, so the unclaim is undone");
        assertNotNull(plugin.claims().claimAt(new ChunkPos("world", 0, 0)));
        assertEquals(150.0, economy.getBalance(alice), 1e-9);
        assertEquals("CANCELLED", txState("REFUND"));
    }

    @Test
    void crashAfterTheRefundMovedDoesNotPayItAgain() throws Exception {
        PlayerMock alice = join("Alice", 250);
        paidClaim(alice);
        ledger.dieAfterApply = true;
        assertThrows(Died.class, () -> plugin.claims().unclaim(alice, new ChunkPos("world", 0, 0)));
        ledger.dieAfterApply = false;
        restart();
        restart();
        assertEquals(200.0, economy.getBalance(alice), 1e-9, "refunded exactly once");
        assertEquals(0, storedChunks());
        assertEquals("DONE", txState("REFUND"));
        // the unclaim cannot be repeated for a second refund
        plugin.claims().loadAll();
        assertTrue(plugin.claims().claimsOf(alice.getUniqueId()).isEmpty(), "the claim row without chunks is cleaned up");
        assertEquals(ClaimResult.NOT_CLAIMED, plugin.claims().unclaim(alice, new ChunkPos("world", 0, 0)));
        assertEquals(200.0, economy.getBalance(alice), 1e-9);
    }

    private ClaimService.BuyResult buy(PlayerMock p, int n) throws Exception {
        var future = plugin.claims().buyChunks(p, n);
        for (int i = 0; i < 200 && !future.isDone(); i++) {
            Thread.sleep(10);
            settle();
        }
        return future.get();
    }

    @Test
    void claimBlocksAreBoughtThroughTheJournal() throws Exception {
        plugin.settingsFile().set("claim-blocks.buy-price", 10.0);
        plugin.settingsFile().save();
        plugin.reload();
        PlayerMock alice = join("Alice", 100);
        assertEquals(ClaimService.BuyResult.BOUGHT, buy(alice, 3));
        assertEquals(70.0, economy.getBalance(alice), 1e-9);
        assertEquals(3, boughtBlocks(alice.getUniqueId()));
        assertEquals(3, plugin.claims().extraChunks(alice.getUniqueId())[1]);
        assertEquals("DONE", txState("BLOCKS"));
    }

    @Test
    void crashBeforeTheMoneyMovedTakesTheBoughtBlocksBack() throws Exception {
        plugin.settingsFile().set("claim-blocks.buy-price", 10.0);
        plugin.settingsFile().save();
        plugin.reload();
        PlayerMock alice = join("Alice", 100);
        ledger.dieBeforeApply = true;
        assertEquals(ClaimService.BuyResult.ERROR, buy(alice, 3), "the purchase died");
        ledger.dieBeforeApply = false;
        assertEquals(3, boughtBlocks(alice.getUniqueId()), "written with the intent");
        restart();
        assertEquals(0, boughtBlocks(alice.getUniqueId()));
        assertEquals(100.0, economy.getBalance(alice), 1e-9);
        assertEquals("CANCELLED", txState("BLOCKS"));
    }

    @Test
    void crashAfterTheMoneyMovedKeepsTheBoughtBlocks() throws Exception {
        plugin.settingsFile().set("claim-blocks.buy-price", 10.0);
        plugin.settingsFile().save();
        plugin.reload();
        PlayerMock alice = join("Alice", 100);
        ledger.dieAfterApply = true;
        assertEquals(ClaimService.BuyResult.ERROR, buy(alice, 3));
        ledger.dieAfterApply = false;
        restart();
        assertEquals(3, boughtBlocks(alice.getUniqueId()));
        assertEquals(70.0, economy.getBalance(alice), 1e-9, "charged once");
        assertEquals("DONE", txState("BLOCKS"));
    }
}
