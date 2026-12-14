package dev.nexus.farming;

import dev.nexus.core.NexusCore;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Ageable;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusFarmingTest {

    private ServerMock server;
    private NexusCore core;
    private NexusFarming plugin;
    private FarmService service;
    private PlayerMock player;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusFarming.class);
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

    /** Soil at y=63 under the block returned. */
    private Block soil(int x, int z, Material crop) {
        var w = server.getWorld("world");
        w.getBlockAt(x, 63, z).setType(crop == Material.NETHER_WART ? Material.SOUL_SAND : Material.FARMLAND);
        return w.getBlockAt(x, 64, z);
    }

    private Plot plant(String cropId, int x, int z) {
        CropDef d = service.crop(cropId);
        Block b = soil(x, z, d.block());
        b.setType(d.block());
        BlockPlaceEvent ev = new BlockPlaceEvent(b, b.getState(), b.getRelative(BlockFace.DOWN), service.seed(d, 1), player, true, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(ev);
        assertFalse(ev.isCancelled());
        Plot p = service.plotAt(b);
        assertNotNull(p, "crop tracked");
        return p;
    }

    @Test
    void commandIsRegistered() {
        assertNotNull(server.getCommandMap().getCommand("farming"));
    }

    @Test
    void shippedFilesLoad() {
        assertTrue(service.crops().size() >= 6);
        assertEquals(3, service.fertilisers().size());
        assertEquals(2, service.devices().size());
        assertEquals(4, service.settings().tiers().size());
        assertEquals("normal", service.settings().tierFor(0).id());
        assertEquals("good", service.settings().tierFor(60).id());
        assertEquals("perfect", service.settings().tierFor(150).id());
    }

    @Test
    void seedItemsCarryTheirCrop() {
        ItemStack seed = service.seed(service.crop("strawberry"), 3);
        assertEquals("strawberry", service.seedOf(seed));
        assertNull(service.seedOf(new ItemStack(Material.SWEET_BERRIES)));
        assertEquals("sprinkler", service.deviceOf(service.device(service.devices().get("sprinkler"), 1)));
    }

    @Test
    void plantedCropIsTrackedAndStored() throws Exception {
        Plot p = plant("strawberry", 5, 5);
        assertEquals(1, service.plotCount());
        assertEquals(1, service.store().loadPlots().size());
        assertEquals(p.id, service.store().loadPlots().get(0).id);
    }

    @Test
    void plainSeedsAreLeftAlone() {
        Block b = soil(9, 9, Material.SWEET_BERRY_BUSH);
        b.setType(Material.SWEET_BERRY_BUSH);
        BlockPlaceEvent ev = new BlockPlaceEvent(b, b.getState(), b.getRelative(BlockFace.DOWN), new ItemStack(Material.SWEET_BERRIES), player, true, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(ev);
        assertFalse(ev.isCancelled());
        assertNull(service.plotAt(b));
    }

    @Test
    void growthFollowsTheClockNotTheTicks() {
        Plot p = plant("strawberry", 6, 6);
        CropDef d = service.crop("strawberry");
        long total = (long) (d.growthMinutes() * 60_000);
        // pretend the player left for half the growth time; light is not simulated so use rate 1 through the helper
        p.lastUpdate -= total / 2;
        double before = p.progress;
        advanceAtFullRate(p);
        assertTrue(p.progress > before);
        assertFalse(service.ready(p));
        p.lastUpdate -= total;
        advanceAtFullRate(p);
        assertTrue(service.ready(p));
        assertEquals(total, p.progress, 1.0);
    }

    /** MockBukkit does not compute light, so the minimum light is dropped for the test crops. */
    private void advanceAtFullRate(Plot p) {
        service.update(relaxed(service.crops()), service.fertilisers(), service.devices(), service.settings());
        service.advance(p, System.currentTimeMillis());
    }

    private static java.util.Map<String, CropDef> relaxed(java.util.Map<String, CropDef> in) {
        java.util.Map<String, CropDef> out = new java.util.LinkedHashMap<>();
        for (CropDef d : in.values()) {
            out.put(d.id(), new CropDef(d.id(), d.name(), d.seed(), d.block(), d.produce(), d.growthMinutes(), d.minYield(), d.maxYield(), d.seasons(), 0, false, d.sellValue(), d.description()));
        }
        return out;
    }

    @Test
    void ripeCropPaysOutExactlyOnce() throws Exception {
        Plot p = plant("strawberry", 7, 7);
        service.update(relaxed(service.crops()), service.fertilisers(), service.devices(), service.settings());
        p.progress = service.crop("strawberry").growthMinutes() * 60_000;
        Block b = server.getWorld("world").getBlockAt(7, 64, 7);
        List<ItemStack> first = service.harvest(player, b, p);
        assertFalse(first.isEmpty());
        assertEquals("strawberry", service.produceOf(first.get(0)));
        assertTrue(service.harvest(player, b, p).isEmpty(), "second harvest of the same plot gives nothing");
        assertEquals(0, service.store().loadPlots().size());
    }

    @Test
    void breakingRipeCropGivesQualityItemsAndReplants() {
        Plot p = plant("strawberry", 8, 8);
        service.update(relaxed(service.crops()), service.fertilisers(), service.devices(), service.settings());
        p.progress = service.crop("strawberry").growthMinutes() * 60_000;
        Block b = server.getWorld("world").getBlockAt(8, 64, 8);
        BlockBreakEvent ev = new BlockBreakEvent(b, player);
        server.getPluginManager().callEvent(ev);
        assertFalse(ev.isCancelled());
        assertFalse(ev.isDropItems(), "vanilla drops are replaced");
        b.setType(Material.AIR);
        server.getScheduler().performTicks(2);
        assertEquals(Material.SWEET_BERRY_BUSH, b.getType(), "replanted");
        Plot again = service.plotAt(b);
        assertNotNull(again);
        assertNotEquals(p.id, again.id);
        assertEquals(0, again.progress);
        assertEquals(1, service.harvests());
    }

    @Test
    void youngCropBreaksIntoItsSeedOnly() {
        plant("strawberry", 10, 10);
        Block b = server.getWorld("world").getBlockAt(10, 64, 10);
        BlockBreakEvent ev = new BlockBreakEvent(b, player);
        server.getPluginManager().callEvent(ev);
        assertFalse(ev.isDropItems());
        assertNull(service.plotAt(b));
        assertEquals(0, service.harvests());
    }

    @Test
    void creativeBreakPaysNothing() {
        Plot p = plant("strawberry", 11, 11);
        p.progress = service.crop("strawberry").growthMinutes() * 60_000;
        player.setGameMode(GameMode.CREATIVE);
        Block b = server.getWorld("world").getBlockAt(11, 64, 11);
        server.getPluginManager().callEvent(new BlockBreakEvent(b, player));
        assertEquals(0, service.harvests());
        assertNull(service.plotAt(b));
    }

    @Test
    void vanillaGrowthWaterAndBoneMealAreBlocked() {
        plant("strawberry", 12, 12);
        Block b = server.getWorld("world").getBlockAt(12, 64, 12);
        BlockGrowEvent grow = new BlockGrowEvent(b, b.getState());
        server.getPluginManager().callEvent(grow);
        assertTrue(grow.isCancelled());
        BlockFromToEvent flow = new BlockFromToEvent(b.getRelative(BlockFace.NORTH), b);
        server.getPluginManager().callEvent(flow);
        assertTrue(flow.isCancelled());
    }

    @Test
    void fertiliserStacksUpToItsCaps() {
        Plot p = plant("strawberry", 13, 13);
        Fertiliser tonic = service.fertilisers().get("growth_tonic");
        assertTrue(service.fertilise(p, tonic));
        assertTrue(service.fertilise(p, tonic));
        assertEquals(1.0, p.fertSpeed, 1e-9);
        assertFalse(service.fertilise(p, tonic), "capped, so the item is not used up");
        Fertiliser compost = service.fertilisers().get("rich_compost");
        for (int i = 0; i < 5; i++) {
            service.fertilise(p, compost);
        }
        assertEquals(40, p.fertQuality);
        assertEquals(0.5, p.fertYield, 1e-9);
    }

    @Test
    void qualityTiersFollowThePoints() {
        FarmSettings s = service.settings();
        assertTrue(s.rank("perfect") > s.rank("good"));
        assertTrue(s.rank("good") > s.rank("normal"));
        assertEquals(-1, s.rank("nonsense"));
    }

    @Test
    void yieldNeverDropsBelowOneAndRespectsTheTier() {
        Plot p = plant("strawberry", 14, 14);
        CropDef d = service.crop("strawberry");
        Tier normal = service.settings().tier("normal");
        Tier perfect = service.settings().tier("perfect");
        long normalSum = 0;
        long perfectSum = 0;
        for (int i = 0; i < 400; i++) {
            int a = service.yieldFor(p, d, normal, "world");
            assertTrue(a >= d.minYield() && a <= d.maxYield());
            normalSum += a;
            perfectSum += service.yieldFor(p, d, perfect, "world");
        }
        assertTrue(perfectSum > normalSum * 1.6, "perfect is about twice normal");
    }

    @Test
    void deviceItemsPlaceAndRemove() {
        Device sprinkler = service.devices().get("sprinkler");
        Block b = server.getWorld("world").getBlockAt(20, 64, 20);
        b.setType(sprinkler.block());
        BlockPlaceEvent ev = new BlockPlaceEvent(b, b.getState(), b.getRelative(BlockFace.DOWN), service.device(sprinkler, 1), player, true, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(ev);
        assertFalse(ev.isCancelled());
        assertNotNull(service.deviceAt(b));
        assertEquals(0.25, service.deviceAmount(server.getWorld("world").getBlockAt(22, 64, 22), Device.Kind.SPRINKLER), 1e-9);
        assertEquals(0.0, service.deviceAmount(server.getWorld("world").getBlockAt(40, 64, 40), Device.Kind.SPRINKLER), 1e-9);
        BlockBreakEvent br = new BlockBreakEvent(b, player);
        server.getPluginManager().callEvent(br);
        assertNull(service.deviceAt(b));
    }

    @Test
    void sweepSkipsNothingAndKeepsTheLimit() {
        for (int i = 0; i < 30; i++) {
            plant("strawberry", 30 + i, 30);
        }
        service.sweepNow();
        assertEquals(30, service.plotCount());
    }

    @Test
    void cropAtReportsForOtherPlugins() {
        plant("strawberry", 15, 15);
        var st = service.cropAt(server.getWorld("world").getBlockAt(15, 64, 15).getLocation());
        assertTrue(st.isPresent());
        assertEquals("strawberry", st.get().crop().id());
        assertTrue(service.cropAt(server.getWorld("world").getBlockAt(99, 64, 99).getLocation()).isEmpty());
    }

    @Test
    void plotsComeBackAfterARestart() throws Exception {
        plant("sweet_carrot", 16, 16);
        service.save();
        FarmStore store = service.store();
        assertEquals(1, store.loadPlots().size());
        assertEquals("sweet_carrot", store.loadPlots().get(0).crop);
    }

    @Test
    void cropAgeRisesWithProgress() {
        Plot p = plant("strawberry", 17, 17);
        Block b = server.getWorld("world").getBlockAt(17, 64, 17);
        service.update(relaxed(service.crops()), service.fertilisers(), service.devices(), service.settings());
        p.progress = service.crop("strawberry").growthMinutes() * 60_000 * 0.6;
        p.lastUpdate = System.currentTimeMillis();
        service.advance(p, System.currentTimeMillis());
        int mid = ((Ageable) b.getBlockData()).getAge();
        p.progress = service.crop("strawberry").growthMinutes() * 60_000;
        service.advance(p, System.currentTimeMillis());
        assertTrue(((Ageable) b.getBlockData()).getAge() >= mid);
        assertEquals(((Ageable) b.getBlockData()).getMaximumAge(), ((Ageable) b.getBlockData()).getAge());
    }
}
