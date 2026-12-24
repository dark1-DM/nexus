package dev.nexus.fishing;

import dev.nexus.core.NexusCore;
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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusFishingTest {

    private ServerMock server;
    private NexusCore core;
    private NexusFishing plugin;
    private FishService service;
    private PlayerMock player;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusFishing.class);
        service = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        player = server.addPlayer("Ada");
        settle();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000));
        server.getScheduler().performTicks(3);
        assertTrue(core.database().awaitQueued(5000));
    }

    /** Ending a tournament saves first, then claims and hands out prizes on further async and main-thread tasks. */
    private void finishDelivery() {
        settle();
        server.getScheduler().waitAsyncTasksFinished();
        settle();
    }

    private <T> T await(CompletableFuture<T> f) {
        for (int i = 0; i < 400 && !f.isDone(); i++) {
            core.database().awaitQueued(5000);
            server.getScheduler().performTicks(1);
        }
        assertTrue(f.isDone());
        return f.join();
    }

    private static Cast cast(String biome, boolean salt, boolean night, boolean rain, String season, int depth, String bait, double luck) {
        return new Cast(biome, salt, night, rain, season, depth, bait, luck, false, 1.0, Set.of());
    }

    @Test
    void commandIsRegistered() {
        assertNotNull(server.getCommandMap().getCommand("fishing"));
    }

    @Test
    void shippedFishLoad() {
        assertTrue(service.fish().size() >= 8);
        assertEquals(3, service.baits().size());
        assertTrue(service.fish().get("sunken_chest").special());
        assertEquals(org.bukkit.entity.EntityType.DROWNED, service.fish().get("drowned_hand").mob());
    }

    @Test
    void conditionsKeepWrongFishOut() {
        var all = service.fish().values();
        List<FishDef> river = FishPicker.eligible(all, cast("river", false, false, false, null, 2, null, 0));
        assertTrue(river.stream().anyMatch(f -> f.id().equals("river_trout")));
        assertFalse(river.stream().anyMatch(f -> f.id().equals("bluefin_tuna")), "tuna needs an ocean");
        assertFalse(river.stream().anyMatch(f -> f.id().equals("moon_carp")), "moon carp only at night");
        assertFalse(river.stream().anyMatch(f -> f.id().equals("storm_eel")), "storm eel only in rain");
        List<FishDef> nightRain = FishPicker.eligible(all, cast("river", false, true, true, null, 2, null, 0));
        assertTrue(nightRain.stream().anyMatch(f -> f.id().equals("moon_carp")));
        assertTrue(nightRain.stream().anyMatch(f -> f.id().equals("storm_eel")));
        List<FishDef> sea = FishPicker.eligible(all, cast("deep_ocean", true, false, false, null, 8, null, 0));
        assertTrue(sea.stream().anyMatch(f -> f.id().equals("bluefin_tuna")));
        assertFalse(sea.stream().anyMatch(f -> f.id().equals("pike")), "pike is freshwater");
        assertFalse(FishPicker.eligible(all, cast("deep_ocean", true, false, false, null, 1, null, 0)).stream().anyMatch(f -> f.id().equals("bluefin_tuna")), "too shallow");
    }

    @Test
    void baitAndLuckShiftTheOdds() {
        var all = service.fish().values();
        Cast plain = cast("river", false, false, false, null, 2, null, 0);
        Cast worm = cast("river", false, false, false, null, 2, "worm", 0);
        FishDef trout = service.fish().get("river_trout");
        assertEquals(trout.weight() * 2.0, FishPicker.weightOf(trout, worm), 1e-9);
        assertEquals(trout.weight(), FishPicker.weightOf(trout, plain), 1e-9);
        FishDef koi = service.fish().get("golden_koi");
        assertTrue(FishPicker.weightOf(koi, cast("river", false, false, false, null, 2, null, 10)) > FishPicker.weightOf(koi, plain));
        assertEquals(FishPicker.weightOf(service.fish().get("pike"), plain), FishPicker.weightOf(service.fish().get("pike"), cast("river", false, false, false, null, 2, null, 10)), 1e-9);
        Random r = new Random(7);
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < 4000; i++) {
            counts.merge(FishPicker.pick(all, plain, r).id(), 1, Integer::sum);
        }
        int plainTrout = counts.getOrDefault("river_trout", 0);
        counts.clear();
        for (int i = 0; i < 4000; i++) {
            counts.merge(FishPicker.pick(all, worm, r).id(), 1, Integer::sum);
        }
        assertTrue(counts.getOrDefault("river_trout", 0) > plainTrout * 1.2);
    }

    @Test
    void nothingFitsGivesNull() {
        assertNull(FishPicker.pick(List.of(), cast("river", false, false, false, null, 2, null, 0), new Random(1)));
    }

    @Test
    void sizeAndWeightStayInRange() {
        FishDef d = service.fish().get("pike");
        Random r = new Random(3);
        for (int i = 0; i < 200; i++) {
            double size = FishPicker.rollSize(d, r);
            assertTrue(size >= d.minSize() && size <= d.maxSize());
            double w = FishPicker.weightKg(d, size, 1.0);
            assertTrue(w > 0);
            assertTrue(FishPicker.weightKg(d, d.maxSize(), 1.0) >= w);
        }
    }

    @Test
    void fishItemsCarryTheirData() {
        FishDef d = service.fish().get("pike");
        ItemStack s = service.fishItem(d, 77.5, 3.21, player.getUniqueId());
        assertEquals("pike", service.fishOf(s));
        assertEquals(77.5, service.sizeOf(s), 1e-9);
        assertEquals(3.21, service.weightOf(s), 1e-9);
        assertTrue(service.valueOf(s) > 0);
        assertNull(service.fishOf(new ItemStack(Material.SALMON)));
        assertTrue(service.valueOf(service.fishItem(d, d.maxSize(), 3, null)) > service.valueOf(service.fishItem(d, d.minSize(), 1, null)));
    }

    @Test
    void baitIsSpentOncePerUse() {
        BaitDef worm = service.baits().get("worm");
        player.getInventory().setItemInOffHand(service.baitItem(worm, 2));
        assertEquals(worm, service.baitIn(player));
        assertTrue(service.spendBait(player, worm));
        assertEquals(1, player.getInventory().getItemInOffHand().getAmount());
        assertTrue(service.spendBait(player, worm));
        assertNull(service.baitIn(player));
        assertFalse(service.spendBait(player, worm), "nothing left to spend");
        assertEquals(2, service.baitUsed());
    }

    @Test
    void ordinaryItemIsNotBait() {
        player.getInventory().setItemInOffHand(new ItemStack(Material.ROTTEN_FLESH, 5));
        assertNull(service.baitIn(player));
    }

    @Test
    void recordsAndCollectionAreStored() {
        FishDef d = service.fish().get("pike");
        var first = await(service.store().recordCatch(player.getUniqueId(), d.id(), 50, 2.0, 1000));
        assertTrue(first.newSpecies());
        assertTrue(first.newRecord());
        assertEquals(1, first.species());
        var smaller = await(service.store().recordCatch(player.getUniqueId(), d.id(), 40, 1.0, 2000));
        assertFalse(smaller.newSpecies());
        assertFalse(smaller.newRecord());
        var bigger = await(service.store().recordCatch(player.getUniqueId(), d.id(), 60, 3.0, 3000));
        assertTrue(bigger.newRecord());
        var log = await(service.store().log(player.getUniqueId()));
        assertEquals(3, log.get("pike").count());
        assertEquals(3.0, log.get("pike").weight(), 1e-9);
        assertEquals(1000, log.get("pike").firstAt());
    }

    @Test
    void tournamentScoresAndEndsOnceWithPrizes() throws Exception {
        PlayerMock bob = server.addPlayer("Bob");
        settle();
        var t = service.startTournament(Tournament.Scoring.WEIGHT, 10);
        assertNotNull(t);
        assertNull(service.startTournament(Tournament.Scoring.COUNT, 5), "only one at a time");
        FishDef pike = service.fish().get("pike");
        service.caught(player, pike, 80, 4.0);
        service.caught(bob, pike, 60, 2.0);
        service.caught(player, pike, 70, 3.0);
        settle();
        var standings = t.standings();
        assertEquals(player.getUniqueId(), standings.get(0).getKey());
        assertEquals(7.0, standings.get(0).getValue().value, 1e-9);
        assertTrue(service.endTournament());
        assertFalse(service.endTournament(), "already over");
        assertNull(service.tournament());
        finishDelivery();
        assertTrue(service.store().claimPrizes(player.getUniqueId()).isEmpty(), "prize rows were claimed on delivery");
        assertTrue(service.store().claimPrizes(bob.getUniqueId()).isEmpty());
    }

    @Test
    void prizesForOfflinePlayersWaitForTheirJoin() throws Exception {
        service.startTournament(Tournament.Scoring.COUNT, 10);
        FishDef pike = service.fish().get("pike");
        service.caught(player, pike, 80, 4.0);
        settle();
        player.disconnect();
        server.getScheduler().performTicks(2);
        service.endTournament();
        settle();
        // row is still unclaimed because the player was offline when it ended
        var won = service.store().claimPrizes(player.getUniqueId());
        assertEquals(1, won.size());
        assertEquals(1, won.get(0).rank());
        assertTrue(service.store().claimPrizes(player.getUniqueId()).isEmpty(), "second claim gets nothing");
    }

    @Test
    void prizesSurviveAPlayerLeavingBeforeDelivery() throws Exception {
        service.startTournament(Tournament.Scoring.COUNT, 10);
        service.caught(player, service.fish().get("pike"), 80, 4.0);
        settle();
        player.disconnect();
        server.getScheduler().performTicks(2);
        service.endTournament();
        finishDelivery();

        // the claim runs while the player still looks reachable, but they are gone before the hand-out
        service.deliverPrizes(player);
        server.getScheduler().waitAsyncTasksFinished();
        finishDelivery();

        assertEquals(1, service.store().claimPrizes(player.getUniqueId()).size(), "the prize is still waiting");
    }

    @Test
    void scoringModesDiffer() {
        Tournament count = new Tournament(1, Tournament.Scoring.COUNT, 0, 1);
        Tournament weight = new Tournament(2, Tournament.Scoring.WEIGHT, 0, 1);
        Tournament biggest = new Tournament(3, Tournament.Scoring.BIGGEST, 0, 1);
        Tournament points = new Tournament(4, Tournament.Scoring.POINTS, 0, 1);
        var id = player.getUniqueId();
        for (Tournament t : List.of(count, weight, biggest, points)) {
            t.add(id, 2.0, Rarity.COMMON);
            t.add(id, 5.0, Rarity.EPIC);
        }
        assertEquals(2, count.scoreOf(id).value, 1e-9);
        assertEquals(7, weight.scoreOf(id).value, 1e-9);
        assertEquals(5, biggest.scoreOf(id).value, 1e-9);
        assertEquals(11, points.scoreOf(id).value, 1e-9);
    }

    @Test
    void runningTournamentSurvivesARestartOfTheService() throws Exception {
        var t = service.startTournament(Tournament.Scoring.COUNT, 30);
        service.caught(player, service.fish().get("pike"), 50, 1.0);
        settle();
        var row = service.store().activeTournament();
        assertNotNull(row);
        assertEquals(t.id, row.id());
        assertEquals(1.0, service.store().scores(row.id()).get(0).score(), 1e-9);
    }

    @Test
    void milestoneIsClaimedOncePerPlayer() throws Exception {
        assertTrue(core.once().claim("fishing-collection", player.getUniqueId() + ":3", "x"));
        assertFalse(core.once().claim("fishing-collection", player.getUniqueId() + ":3", "x"));
    }
}
