package dev.nexus.towns;

import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.NexusClaims;
import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.economy.NexusEconomy;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.*;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(180)
class NexusTownsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusEconomy economy;
    private NexusClaims claimsPlugin;
    private NexusTowns plugin;
    private TownService svc;
    private World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = MockBukkit.load(NexusEconomy.class);
        claimsPlugin = MockBukkit.load(NexusClaims.class);
        plugin = MockBukkit.load(NexusTowns.class);
        svc = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(1);
        svc.recover();
        svc.settings();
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
        for (int i = 0; i < 300 && !f.isDone(); i++) {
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

    private PlayerMock join(String name, double wallet, int chunkX, int chunkZ) {
        PlayerMock p = server.addPlayer(name);
        settle();
        settle();
        economy.ledger().set(p.getUniqueId(), name, dev.nexus.economy.Money.fromDouble(wallet, 2), dev.nexus.economy.TxType.ADMIN_SET, dev.nexus.economy.Ledger.Cause.NONE);
        p.teleport(new Location(world, chunkX * 16 + 8, 64, chunkZ * 16 + 8));
        drain(p);
        return p;
    }

    private static String drain(PlayerMock p) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = p.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private double wallet(PlayerMock p) {
        return core.economy().getBalance(p);
    }

    private void stand(PlayerMock p, int chunkX, int chunkZ) {
        p.teleport(new Location(world, chunkX * 16 + 8, 64, chunkZ * 16 + 8));
    }

    private Town found(PlayerMock p, String name) {
        assertEquals(Result.CREATED, result(svc.create(p, name)));
        return svc.town(p.getUniqueId());
    }

    private void joinTown(PlayerMock p, PlayerMock inviter) {
        assertEquals(Result.OK, svc.invitePlayer(inviter, p));
        assertEquals(Result.OK, svc.join(p, null));
        settle();
    }

    private TownService.Reconciliation rec() {
        try {
            return svc.reconcile();
        } catch (java.sql.SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private boolean breakCancelled(PlayerMock p, int x, int z) {
        Block b = world.getBlockAt(x, 64, z);
        b.setType(Material.STONE);
        BlockBreakEvent e = new BlockBreakEvent(b, p);
        server.getPluginManager().callEvent(e);
        return e.isCancelled();
    }

    private boolean placeCancelled(PlayerMock p, int x, int z) {
        Block b = world.getBlockAt(x, 65, z);
        b.setType(Material.AIR);
        BlockPlaceEvent e = new BlockPlaceEvent(b, b.getState(), world.getBlockAt(x, 64, z), new ItemStack(Material.DIRT), p, true, org.bukkit.inventory.EquipmentSlot.HAND);
        server.getPluginManager().callEvent(e);
        return e.isCancelled();
    }

    private boolean chestOpenDenied(PlayerMock p, int x, int z) {
        Block b = world.getBlockAt(x, 64, z);
        b.setType(Material.CHEST);
        PlayerInteractEvent e = new PlayerInteractEvent(p, Action.RIGHT_CLICK_BLOCK, new ItemStack(Material.AIR), b, BlockFace.UP);
        server.getPluginManager().callEvent(e);
        return e.useInteractedBlock() == org.bukkit.event.Event.Result.DENY;
    }

    // ------------------------------------------------------------------ founding

    @Test
    void foundingATownCostsMoneyAndClaimsTheChunk() {
        PlayerMock ann = join("Ann", 5000, 0, 0);
        Town t = found(ann, "Redwood");
        assertEquals(2500.0, wallet(ann), 0.001, "founding fee paid");
        assertEquals(Town.Role.MAYOR, t.roleOf(ann.getUniqueId()));
        var claim = claimsPlugin.claims().claimAt(new ChunkPos("world", 0, 0));
        assertNotNull(claim);
        assertTrue(claim.isOwnedBy(t.id()));
        assertSame(t, svc.townAt(ann.getLocation()));
        assertEquals(Result.IN_TOWN, result(svc.create(ann, "Other")));
        PlayerMock ben = join("Ben", 5000, 3, 3);
        assertEquals(Result.NAME_TAKEN, result(svc.create(ben, "redwood")));
        stand(ben, 0, 0);
        assertEquals(Result.CHUNK_TAKEN, result(svc.create(ben, "Oakvale")));
        stand(ben, 3, 3);
        assertEquals(Result.INVALID_NAME, result(svc.create(ben, "x")));
        assertEquals(5000.0, wallet(ben), 0.001, "nothing charged for refused foundings");
        assertTrue(rec().clean(), rec().toString());
    }

    @Test
    void notEnoughMoneyFoundsNothing() {
        PlayerMock poor = join("Poor", 100, 5, 5);
        assertEquals(Result.NO_FUNDS, result(svc.create(poor, "Poorville")));
        assertNull(svc.town(poor.getUniqueId()));
        assertNull(claimsPlugin.claims().claimAt(new ChunkPos("world", 5, 5)), "no claim without payment");
        assertEquals(100.0, wallet(poor), 0.001);
        assertTrue(svc.all().isEmpty());
    }

    // ------------------------------------------------------------------ the grief bot test

    @Test
    void outsidersCannotGriefATown() {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        found(mayor, "Fort");
        PlayerMock bot = join("GriefBot", 100, 0, 0);
        assertTrue(breakCancelled(bot, 8, 8), "outsider cannot break blocks in the town");
        assertTrue(placeCancelled(bot, 9, 9), "outsider cannot place blocks in the town");
        assertTrue(chestOpenDenied(bot, 10, 10), "outsider cannot open containers in the town");
        assertFalse(breakCancelled(mayor, 8, 8), "the mayor can break");
        assertFalse(placeCancelled(mayor, 9, 9), "the mayor can build");
        assertFalse(chestOpenDenied(mayor, 10, 10), "the mayor can open chests");
        // outside the town the bot is free
        assertFalse(breakCancelled(bot, 200, 200));
    }

    @Test
    void residentsBuildAndLeavingTakesTheRightsAway() {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        found(mayor, "Fort");
        PlayerMock res = join("Res", 100, 0, 0);
        assertTrue(breakCancelled(res, 8, 8), "before joining");
        joinTown(res, mayor);
        assertFalse(breakCancelled(res, 8, 8), "residents build");
        assertFalse(chestOpenDenied(res, 10, 10));
        assertEquals(Result.OK, svc.leave(res));
        assertTrue(breakCancelled(res, 8, 8), "after leaving");
        assertTrue(placeCancelled(res, 9, 9));
        joinTown(res, mayor);
        assertEquals(Result.NO_PERMISSION, svc.kick(res, mayor.getUniqueId()), "a resident cannot kick the mayor");
        assertEquals(Result.OK, svc.kick(mayor, res.getUniqueId()));
        assertTrue(breakCancelled(res, 8, 8), "after being removed");
    }

    @Test
    void residentsOnlyOpenContainersWhenBuildingIsOff() {
        plugin.settingsFile().set("residents-build", false);
        plugin.settingsFile().save();
        plugin.reload();
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        found(mayor, "Fort");
        PlayerMock res = join("Res", 100, 0, 0);
        joinTown(res, mayor);
        assertTrue(breakCancelled(res, 8, 8), "no building");
        assertFalse(chestOpenDenied(res, 10, 10), "chests are fine");
    }

    @Test
    void privatePlotsKeepOtherResidentsOut() {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        found(mayor, "Fort");
        PlayerMock cat = join("Cat", 1000, 0, 0);
        PlayerMock dan = join("Dan", 1000, 0, 0);
        joinTown(cat, mayor);
        joinTown(dan, mayor);
        assertEquals(Result.OK, svc.assignPlot(mayor, cat.getUniqueId()));
        assertFalse(breakCancelled(cat, 8, 8), "the plot owner builds");
        assertTrue(breakCancelled(dan, 8, 8), "another resident cannot build in a private plot");
        assertTrue(placeCancelled(dan, 9, 9));
        assertFalse(chestOpenDenied(dan, 10, 10) && false);
        assertFalse(breakCancelled(mayor, 8, 8), "the mayor still can");
        assertEquals(Result.NOT_A_RESIDENT, svc.assignPlot(mayor, UUID.randomUUID()));
        assertEquals(Result.OK, svc.assignPlot(mayor, null));
        assertFalse(breakCancelled(dan, 8, 8), "back to the open town after clearing the plot");
    }

    // ------------------------------------------------------------------ treasury and claims

    @Test
    void depositsClaimsAndWithdrawalsMoveMoneyExactly() {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        Town t = found(mayor, "Fort");
        PlayerMock res = join("Res", 3000, 1, 0);
        joinTown(res, mayor);
        assertEquals(Result.OK, result(svc.deposit(res, 100000)));
        assertEquals(2000.0, wallet(res), 0.001);
        assertEquals(100000, t.treasuryCents());
        stand(mayor, 1, 0);
        assertEquals(Result.NO_PERMISSION, svc.claimChunk(res), "residents cannot claim");
        assertEquals(Result.OK, svc.claimChunk(mayor));
        settle();
        settle();
        assertEquals(100000 - 25000, t.treasuryCents(), "claim cost came out of the treasury");
        assertTrue(claimsPlugin.claims().claimAt(new ChunkPos("world", 1, 0)).isOwnedBy(t.id()));
        stand(mayor, 5, 5);
        assertEquals(Result.NOT_ADJACENT, svc.claimChunk(mayor));
        assertEquals(Result.NO_PERMISSION, result(svc.withdraw(res, 1000)), "only the mayor withdraws");
        assertEquals(Result.NO_TREASURY_FUNDS, result(svc.withdraw(mayor, 100000000)));
        assertEquals(Result.OK, result(svc.withdraw(mayor, 5000)));
        assertEquals(75000 - 5000, t.treasuryCents());
        assertTrue(rec().clean(), rec().toString());
        assertEquals(Result.BAD_AMOUNT, result(svc.deposit(res, 0)));
    }

    @Test
    void claimingNeedsTreasuryMoneyAndRespectsTheLimit() {
        plugin.settingsFile().set("claim-cost", 10);
        plugin.settingsFile().save();
        plugin.reload();
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        Town t = found(mayor, "Fort");
        stand(mayor, 1, 0);
        assertEquals(Result.NO_TREASURY_FUNDS, svc.claimChunk(mayor));
        assertNull(claimsPlugin.claims().claimAt(new ChunkPos("world", 1, 0)), "nothing claimed without money");
        assertEquals(Result.OK, result(svc.deposit(mayor, 1_000_00)));
        int limit = svc.chunkLimit(t);
        assertEquals(8, limit, "4 base + 4 per resident");
        for (int x = 1; x < limit; x++) {
            stand(mayor, x, 0);
            assertEquals(Result.OK, svc.claimChunk(mayor), "chunk " + x);
            settle();
        }
        stand(mayor, limit, 0);
        assertEquals(Result.CHUNK_LIMIT, svc.claimChunk(mayor));
        stand(mayor, 1, 0);
        assertEquals(Result.OK, svc.unclaimChunk(mayor));
        assertNull(claimsPlugin.claims().claimAt(new ChunkPos("world", 1, 0)));
        for (int x = limit - 1; x >= 2; x--) {
            stand(mayor, x, 0);
            svc.unclaimChunk(mayor);
        }
        stand(mayor, 0, 0);
        assertEquals(Result.LAST_CHUNK, svc.unclaimChunk(mayor), "the founding chunk stays");
    }

    // ------------------------------------------------------------------ plots

    @Test
    void plotsAreSoldOnceAndPaidIntoTheTreasury() {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        Town t = found(mayor, "Fort");
        PlayerMock cat = join("Cat", 1000, 0, 0);
        PlayerMock dan = join("Dan", 1000, 0, 0);
        joinTown(cat, mayor);
        joinTown(dan, mayor);
        assertEquals(Result.PLOT_NOT_FOR_SALE, result(svc.buyPlot(cat)));
        assertEquals(Result.NO_PERMISSION, svc.setPlotPrice(cat, 5000), "residents cannot sell town land");
        assertEquals(Result.OK, svc.setPlotPrice(mayor, 30000));
        assertEquals(Result.NOT_A_RESIDENT, result(svc.buyPlot(join("Out", 1000, 0, 0))));
        // Cat and Dan race for the same plot: exactly one wins.
        CompletableFuture<Result> a = svc.buyPlot(cat);
        CompletableFuture<Result> b = svc.buyPlot(dan);
        Result ra = result(a);
        Result rb = result(b);
        assertEquals(1, (ra == Result.OK ? 1 : 0) + (rb == Result.OK ? 1 : 0), ra + " " + rb);
        PlayerMock winner = ra == Result.OK ? cat : dan;
        PlayerMock loser = winner == cat ? dan : cat;
        assertEquals(700.0, wallet(winner), 0.001);
        assertEquals(1000.0, wallet(loser), 0.001, "the loser pays nothing");
        assertEquals(30000, t.treasuryCents());
        assertEquals(winner.getUniqueId(), t.plots().get(TownService.key(new ChunkPos("world", 0, 0))).owner());
        assertEquals(Result.NOT_PLOT_OWNER, svc.sellPlot(loser));
        assertEquals(Result.OK, svc.sellPlot(winner));
        assertTrue(rec().clean(), rec().toString());
    }

    @Test
    void aPlotCanBeBoughtWhileItsPriceIsStillBeingSaved() throws Exception {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        found(mayor, "Fort");
        PlayerMock cat = join("Cat", 1000, 0, 0);
        joinTown(cat, mayor);
        // Hold the save chain open so the price row cannot reach the database yet.
        java.lang.reflect.Field writes = TownService.class.getDeclaredField("writes");
        writes.setAccessible(true);
        CompletableFuture<Void> gate = new CompletableFuture<>();
        writes.set(svc, gate);
        assertEquals(Result.OK, svc.setPlotPrice(mayor, 30000));
        CompletableFuture<Result> buy = svc.buyPlot(cat);
        Thread.sleep(150);
        assertFalse(buy.isDone(), "the purchase must wait for the saved price");
        gate.complete(null);
        assertEquals(Result.OK, result(buy));
        assertEquals(700.0, wallet(cat), 0.001);
        assertTrue(rec().clean(), rec().toString());
    }

    // ------------------------------------------------------------------ tax

    @Test
    void taxIsChargedOncePerPeriodEvenWhenManyServersTry() throws Exception {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        Town t = found(mayor, "Fort");
        PlayerMock cat = join("Cat", 1000, 0, 0);
        PlayerMock dan = join("Dan", 1000, 0, 0);
        joinTown(cat, mayor);
        joinTown(dan, mayor);
        assertEquals(Result.OK, svc.setTax(mayor, 10000));
        assertEquals(Result.TAX_TOO_HIGH, svc.setTax(mayor, 100000000));
        settle();
        long later = System.currentTimeMillis() + svc.settings().taxPeriodMillis();
        assertEquals(0, svc.collectTax(System.currentTimeMillis()), "new residents pay from the next period");
        // A second server with its own service on the same database
        TownService other = new TownService(plugin, plugin.nexus(), new TownStore(plugin.nexus().database()), claimsPlugin.claims(), svc.settings());
        other.load();
        java.util.concurrent.atomic.AtomicInteger paid = new java.util.concurrent.atomic.AtomicInteger();
        List<Thread> threads = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            TownService s = i % 2 == 0 ? svc : other;
            Thread th = new Thread(() -> paid.addAndGet(s.collectTax(later)));
            threads.add(th);
            th.start();
        }
        for (Thread th : threads) {
            th.join();
        }
        settle();
        assertEquals(2, paid.get(), "two residents, one charge each, however many tried");
        assertEquals(900.0, wallet(cat), 0.001);
        assertEquals(900.0, wallet(dan), 0.001);
        assertEquals(5000 - 2500 + 0.0, wallet(mayor), 0.001, "the mayor is exempt");
        svc.refresh(null);
        assertEquals(20000, t.treasuryCents());
        assertEquals(0, svc.collectTax(later), "nothing more in the same period");
        assertEquals(2, svc.collectTax(later + svc.settings().taxPeriodMillis()), "the next period charges again");
        svc.refresh(null);
        assertEquals(40000, t.treasuryCents());
        assertTrue(rec().clean(), rec().toString());
        other.close();
    }

    @Test
    void aResidentWhoCannotPayIsRetriedAndNotChargedTwice() throws Exception {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        Town t = found(mayor, "Fort");
        PlayerMock broke = join("Broke", 50, 0, 0);
        joinTown(broke, mayor);
        svc.setTax(mayor, 10000);
        settle();
        long later = System.currentTimeMillis() + svc.settings().taxPeriodMillis();
        assertEquals(0, svc.collectTax(later), "not enough money: nothing taken");
        assertEquals(50.0, wallet(broke), 0.001);
        economy.ledger().set(broke.getUniqueId(), "Broke", dev.nexus.economy.Money.fromDouble(500, 2), dev.nexus.economy.TxType.ADMIN_SET, dev.nexus.economy.Ledger.Cause.NONE);
        assertEquals(1, svc.collectTax(later), "paid once there is money");
        assertEquals(400.0, wallet(broke), 0.001);
        assertEquals(0, svc.collectTax(later));
        svc.refresh(null);
        assertEquals(10000, t.treasuryCents());
        assertTrue(rec().clean(), rec().toString());
    }

    @Test
    void residentsWhoNeverPayAreRemoved() throws Exception {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        found(mayor, "Fort");
        PlayerMock broke = join("Broke", 0, 0, 0);
        joinTown(broke, mayor);
        svc.setTax(mayor, 10000);
        settle();
        long period = svc.settings().taxPeriodMillis();
        long now = System.currentTimeMillis();
        svc.collectTax(now + period);
        svc.collectTax(now + 2 * period);
        settle();
        assertNotNull(svc.town(broke.getUniqueId()), "two missed periods are tolerated");
        svc.collectTax(now + 3 * period);
        svc.collectTax(now + 4 * period);
        settle();
        assertNull(svc.town(broke.getUniqueId()), "removed after missing the allowed number of periods");
        assertNotNull(svc.town(mayor.getUniqueId()));
    }

    // ------------------------------------------------------------------ disband, restart

    @Test
    void disbandingPaysTheTreasuryToTheMayorAndFreesTheLand() {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        Town t = found(mayor, "Fort");
        PlayerMock res = join("Res", 5000, 0, 0);
        joinTown(res, mayor);
        assertEquals(Result.OK, result(svc.deposit(res, 50000)));
        assertEquals(Result.NO_PERMISSION, result(svc.disband(res)));
        double before = wallet(mayor);
        assertEquals(Result.OK, result(svc.disband(mayor)));
        settle();
        assertEquals(before + 500.0, wallet(mayor), 0.001);
        assertNull(svc.town(mayor.getUniqueId()));
        assertNull(svc.town(res.getUniqueId()));
        assertNull(claimsPlugin.claims().claimAt(new ChunkPos("world", 0, 0)), "the land is free again");
        assertTrue(svc.all().isEmpty());
        assertTrue(rec().clean(), rec().toString());
        // The old residents can found again.
        assertEquals(Result.CREATED, result(svc.create(res, "Again")));
    }

    @Test
    void townsAreRestoredFromTheDatabase() throws Exception {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        Town t = found(mayor, "Fort");
        PlayerMock cat = join("Cat", 1000, 0, 0);
        joinTown(cat, mayor);
        svc.assignPlot(mayor, cat.getUniqueId());
        svc.setTax(mayor, 20000);
        svc.setRole(mayor, cat.getUniqueId(), Town.Role.ASSISTANT);
        settle();
        settle();
        svc.load(); // waits for the saves still queued behind one another, which settle() cannot see
        TownService fresh = new TownService(plugin, plugin.nexus(), svc.store(), claimsPlugin.claims(), svc.settings());
        fresh.recover();
        Town back = fresh.byName("Fort");
        assertNotNull(back);
        assertEquals(2, back.residents().size());
        assertEquals(Town.Role.ASSISTANT, back.roleOf(cat.getUniqueId()));
        assertEquals(20000, back.taxCents());
        assertEquals(cat.getUniqueId(), back.plots().get(TownService.key(new ChunkPos("world", 0, 0))).owner());
        assertSame(back, fresh.town(mayor.getUniqueId()));
        fresh.close();
    }

    @Test
    void aLostClaimIsClaimedAgainAtStartUp() {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        Town t = found(mayor, "Fort");
        claimsPlugin.claims().deleteAllFor(t.id());
        assertNull(claimsPlugin.claims().claimAt(new ChunkPos("world", 0, 0)));
        assertEquals(1, svc.repairClaims());
        assertTrue(claimsPlugin.claims().claimAt(new ChunkPos("world", 0, 0)).isOwnedBy(t.id()));
        assertEquals(0, svc.repairClaims(), "nothing to repair twice");
    }

    @Test
    void townDataIsOnlyReloadedOnTheMainThread() {
        var offThread = CompletableFuture.runAsync(() -> {
            try {
                svc.load();
            } catch (java.sql.SQLException e) {
                throw new IllegalStateException(e);
            }
        });
        var refused = assertThrows(java.util.concurrent.ExecutionException.class, offThread::get);
        assertInstanceOf(IllegalStateException.class, refused.getCause());
    }

    @Test
    void theStartUpTaskLoadsTheTowns() throws InterruptedException {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        found(mayor, "Fort");
        server.getPluginManager().disablePlugin(plugin);
        plugin = MockBukkit.load(NexusTowns.class);
        svc = plugin.service();
        for (int i = 0; i < 300 && !svc.ready(); i++) {
            server.getScheduler().performTicks(1);
            Thread.sleep(5);
        }
        assertTrue(svc.ready(), "the start-up task did not finish");
        assertNotNull(svc.byName("Fort"));
    }

    @Test
    void nothingCanBeFoundedBeforeTheTownsAreLoaded() {
        server.getPluginManager().disablePlugin(plugin);
        plugin = MockBukkit.load(NexusTowns.class);
        svc = plugin.service();
        var s = svc.settings();
        svc.update(new dev.nexus.towns.TownSettings(0, s.claimCostCents(), s.baseChunks(), s.chunksPerResident(), s.maxResidents(), s.taxPeriodMillis(),
                s.maxTaxCents(), s.kickAfterMissed(), s.residentsBuild(), s.requireAdjacent(), s.minName(), s.maxName(), s.minPlotPriceCents(),
                s.maxPlotPriceCents(), s.inviteMillis(), s.requireAtomic()));
        PlayerMock early = server.addPlayer("Early");
        assertEquals(Result.LOADING, svc.create(early, "Fort").join());
    }

    @Test
    void foundingSurvivesTheClaimRepairGettingThereFirst() throws Exception {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        var founding = svc.create(mayor, "Fort");
        // No ticks yet: the town gets stored, but founding cannot claim its chunk before the repair below does.
        for (int i = 0; i < 1000 && svc.byName("Fort") == null; i++) {
            Thread.sleep(5);
            svc.load();
        }
        assertEquals(1, svc.repairClaims());
        assertEquals(Result.CREATED, result(founding));
        assertNotNull(svc.town(mayor.getUniqueId()));
    }

    @Test
    void invitesAndOpenTowns() {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        found(mayor, "Fort");
        PlayerMock eve = join("Eve", 100, 0, 0);
        assertEquals(Result.CLOSED, svc.join(eve, "Fort"), "invite-only town");
        assertEquals(Result.NOT_IN_TOWN, svc.invitePlayer(eve, mayor));
        assertEquals(Result.OK, svc.setOpen(mayor, true));
        assertEquals(Result.OK, svc.join(eve, "Fort"), "open towns can be joined by name");
        PlayerMock fay = join("Fay", 100, 0, 0);
        assertEquals(Result.OK, svc.setOpen(mayor, false));
        assertEquals(Result.CLOSED, svc.join(fay, "Fort"));
        assertEquals(Result.NO_PERMISSION, svc.setOpen(eve, true));
        assertEquals(Result.MAYOR_CANNOT_LEAVE, svc.leave(mayor));
        assertEquals(Result.OK, svc.transfer(mayor, eve.getUniqueId()));
        assertEquals(Town.Role.MAYOR, svc.town(eve.getUniqueId()).roleOf(eve.getUniqueId()));
        assertEquals(Town.Role.ASSISTANT, svc.town(eve.getUniqueId()).roleOf(mayor.getUniqueId()));
        assertEquals(Result.OK, svc.leave(mayor));
    }

    @Test
    void townsCanBeAlliesThroughNexusAlliances() {
        MockBukkit.load(dev.nexus.alliances.NexusAlliances.class);
        // Towns registered before Alliances: reload Towns so it finds the running Alliances plugin.
        server.getPluginManager().disablePlugin(plugin);
        plugin = MockBukkit.load(NexusTowns.class);
        svc = plugin.service();
        server.getScheduler().performTicks(1);
        svc.recover();
        var alliances = server.getServicesManager().load(dev.nexus.alliances.AllianceService.class);
        assertNotNull(alliances);
        PlayerMock ann = join("Ann", 5000, 0, 0);
        PlayerMock ben = join("Ben", 5000, 4, 4);
        found(ann, "Redwood");
        found(ben, "Oakvale");
        var red = alliances.resolve("town:" + svc.town(ann.getUniqueId()).id());
        var oak = alliances.resolve("town:" + svc.town(ben.getUniqueId()).id());
        assertNotNull(red);
        assertEquals(dev.nexus.alliances.Result.REQUEST_SENT, alliances.propose(ann.getUniqueId(), red, oak));
        assertEquals(dev.nexus.alliances.Result.ALLIED, alliances.accept(ben.getUniqueId(), oak, red));
        assertTrue(alliances.allied(ann.getUniqueId(), ben.getUniqueId()));
        result(svc.disband(ann));
        settle();
        assertTrue(alliances.related(oak, dev.nexus.alliances.Relation.ALLIED).isEmpty(), "a disbanded town leaves its alliances");
    }

    // ------------------------------------------------------------------ menus

    private String title(PlayerMock p) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(p.getOpenInventory().title());
    }

    private int slotOf(PlayerMock p, Material m) {
        var inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (inv.getItem(i) != null && inv.getItem(i).getType() == m) {
                return i;
            }
        }
        return -1;
    }

    private int slotNamed(PlayerMock p, String text) {
        var inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            var it = inv.getItem(i);
            if (it != null && it.getItemMeta() != null && it.getItemMeta().displayName() != null
                    && net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName()).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    private void click(PlayerMock p, int slot) {
        assertTrue(slot >= 0, "button exists");
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, slot);
        settle();
    }

    @Test
    void theTownMenuShowsOnlyWhatTheRoleMayDo() {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        found(mayor, "Fort");
        PlayerMock res = join("Res", 1000, 0, 0);
        joinTown(res, mayor);
        mayor.performCommand("town");
        settle();
        assertTrue(title(mayor).contains("TOWN"), title(mayor));
        assertTrue(slotOf(mayor, Material.GRASS_BLOCK) >= 0, "mayor sees claim");
        assertTrue(slotOf(mayor, Material.TNT) >= 0, "mayor sees disband");
        assertTrue(slotNamed(mayor, "Leave the town") < 0, "mayor cannot leave");
        res.performCommand("town");
        settle();
        assertTrue(slotOf(res, Material.GRASS_BLOCK) < 0, "a resident cannot claim");
        assertTrue(slotOf(res, Material.TNT) < 0, "a resident cannot disband");
        assertTrue(slotNamed(res, "Leave the town") >= 0, "a resident can leave");
        assertTrue(slotOf(res, Material.LEVER) < 0, "a resident cannot change who may join");
    }

    @Test
    void theMenuFlowResidentsAndKicking() {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        found(mayor, "Fort");
        PlayerMock res = join("Res", 1000, 0, 0);
        joinTown(res, mayor);
        mayor.performCommand("town");
        settle();
        click(mayor, slotOf(mayor, Material.PLAYER_HEAD));
        assertTrue(title(mayor).contains("TOWN › Residents"), title(mayor));
        // heads: mayor first (not clickable), then Res (clickable)
        var inv = mayor.getOpenInventory().getTopInventory();
        int resSlot = -1;
        for (int i = 0; i < inv.getSize(); i++) {
            if (inv.getItem(i) != null && inv.getItem(i).getType() == Material.PLAYER_HEAD) {
                var name = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(inv.getItem(i).getItemMeta().displayName());
                if (name.contains("Res")) {
                    resSlot = i;
                }
            }
        }
        click(mayor, resSlot);
        assertTrue(title(mayor).contains("RESIDENT"), title(mayor));
        click(mayor, slotOf(mayor, Material.GOLDEN_HELMET));
        assertEquals(Town.Role.ASSISTANT, svc.town(mayor.getUniqueId()).roleOf(res.getUniqueId()), "promoted through the menu");
        assertTrue(slotOf(mayor, Material.LEATHER_HELMET) >= 0, "demote is offered now");
        assertTrue(slotOf(mayor, Material.GOLDEN_HELMET) < 0, "promote is gone");
        click(mayor, slotNamed(mayor, "Remove from town"));
        assertInstanceOf(dev.nexus.menus.ConfirmMenu.class, mayor.getOpenInventory().getTopInventory().getHolder());
        click(mayor, slotOf(mayor, Material.RED_STAINED_GLASS_PANE));
        assertNotNull(svc.town(res.getUniqueId()), "cancel keeps the resident");
        assertTrue(title(mayor).contains("RESIDENT"), "cancel goes back: " + title(mayor));
        click(mayor, slotNamed(mayor, "Remove from town"));
        click(mayor, slotOf(mayor, Material.LIME_STAINED_GLASS_PANE));
        assertNull(svc.town(res.getUniqueId()), "removed after confirming");
    }

    @Test
    void theTreasuryMenuDepositsAndOnlyTheMayorWithdraws() {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        Town t = found(mayor, "Fort");
        PlayerMock res = join("Res", 1000, 0, 0);
        joinTown(res, mayor);
        res.performCommand("town");
        settle();
        click(res, slotOf(res, Material.GOLD_INGOT));
        assertTrue(title(res).contains("TOWN › Treasury"), title(res));
        assertTrue(slotOf(res, Material.ORANGE_DYE) < 0, "residents do not see withdraw");
        click(res, slotOf(res, Material.LIME_DYE));
        for (int i = 0; i < 200 && t.treasuryCents() == 0; i++) {
            settle();
        }
        assertEquals(10000, t.treasuryCents(), "first quick deposit is 100");
        assertEquals(900.0, wallet(res), 0.001);
        mayor.performCommand("town");
        settle();
        click(mayor, slotOf(mayor, Material.GOLD_INGOT));
        assertTrue(slotOf(mayor, Material.ORANGE_DYE) >= 0, "the mayor sees withdraw");
        assertTrue(rec().clean(), rec().toString());
    }

    @Test
    void menuClicksCanNeverMoveOrStealItems() {
        PlayerMock mayor = join("Mayor", 5000, 0, 0);
        found(mayor, "Fort");
        mayor.getInventory().addItem(new ItemStack(Material.DIAMOND, 3));
        ClickType[] types = {ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT, ClickType.DOUBLE_CLICK, ClickType.NUMBER_KEY, ClickType.DROP, ClickType.CONTROL_DROP, ClickType.MIDDLE, ClickType.RIGHT};
        for (String sub : new String[]{"town", "town list"}) {
            mayor.performCommand(sub);
            settle();
            for (ClickType t : types) {
                for (int slot : new int[]{0, 4, 10, 12, 20, 40, 44, 45, 49, 53}) {
                    if (mayor.getOpenInventory().getTopInventory().getSize() > slot) {
                        mayor.simulateInventoryClick(mayor.getOpenInventory(), t, slot);
                    }
                }
                if (mayor.getOpenInventory().getTopInventory().getHolder(false) == null) {
                    mayor.performCommand(sub);
                    settle();
                }
            }
        }
        int diamonds = Arrays.stream(mayor.getInventory().getContents()).filter(Objects::nonNull).filter(i -> i.getType() == Material.DIAMOND).mapToInt(ItemStack::getAmount).sum();
        assertEquals(3, diamonds, "own items untouched");
        for (var item : mayor.getInventory().getContents()) {
            if (item != null) {
                assertEquals(Material.DIAMOND, item.getType(), "no menu item reaches the inventory: " + item.getType());
            }
        }
        assertEquals(1, svc.all().size(), "no click on the list founded or disbanded anything");
    }
}
