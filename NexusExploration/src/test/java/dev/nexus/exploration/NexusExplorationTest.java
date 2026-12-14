package dev.nexus.exploration;

import dev.nexus.core.NexusCore;
import dev.nexus.structures.NexusStructures;
import dev.nexus.structures.PlaceOptions;
import dev.nexus.structures.PlaceResult;
import dev.nexus.structures.StructureService;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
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
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusExplorationTest {

    private ServerMock server;
    private NexusCore core;
    private NexusExploration plugin;
    private ExplorationService service;
    private StructureService structures;
    private World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        MockBukkit.load(NexusStructures.class);
        plugin = MockBukkit.load(NexusExploration.class);
        plugin.settingsFile().set("discover.caves", false); // the mock world has no sky light data
        service = plugin.service();
        structures = server.getServicesManager().load(StructureService.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        settle();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(3);
        assertTrue(core.database().awaitQueued(5000));
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        settle();
        settle();
        assertTrue(service.loaded(p.getUniqueId()), "player data loaded");
        return p;
    }

    private <T> T await(CompletableFuture<T> f) {
        for (int i = 0; i < 400 && !f.isDone(); i++) {
            core.database().awaitQueued(5000);
            server.getScheduler().performTicks(1);
        }
        assertTrue(f.isDone());
        return f.join();
    }

    @Test
    void discoveriesCountOnceAndSurviveARejoin() {
        PlayerMock a = join("Ada");
        assertTrue(service.discover(a, "biome:plains", null));
        assertFalse(service.discover(a, "biome:plains", null), "the same discovery is not counted twice");
        settle();
        assertTrue(service.has(a.getUniqueId(), "biome:plains"));
        a.disconnect();
        settle();
        server.addPlayer(a);
        PlayerMock again = a;
        settle();
        settle();
        assertTrue(service.has(again.getUniqueId(), "biome:plains"), "found again from the database");
        assertFalse(service.discover(again, "biome:plains", null));
    }

    @Test
    void biomeDiscoveryHappensWhereThePlayerStands() {
        PlayerMock a = join("Ada");
        a.teleport(new Location(world, 0, 70, 0));
        service.check(a);
        settle();
        assertTrue(service.discovered(a.getUniqueId()).stream().anyMatch(k -> k.startsWith("biome:")), "some biome was found: " + service.discovered(a.getUniqueId()));
    }

    @Test
    void codexPageRewardsAreGivenOnceWhenTheLastEntryIsFound() {
        PlayerMock a = join("Ada");
        var page = service.catalog().page("underground");
        assertNotNull(page);
        for (var e : page.entries()) {
            service.discover(a, e.key(), null);
            settle();
        }
        settle();
        assertTrue(service.pageDone(a.getUniqueId(), "underground"));
        int amethyst = count(a, Material.AMETHYST_SHARD);
        assertEquals(8, amethyst, "the page reward arrived exactly once");
        // forgetting and finding again does not pay twice
        service.store().removeDiscovery(a.getUniqueId(), "cave:deep").join();
        service.unload(a.getUniqueId());
        service.load(a).join();
        service.discover(a, "cave:deep", null);
        settle();
        settle();
        assertEquals(8, count(a, Material.AMETHYST_SHARD));
    }

    private static int count(PlayerMock p, Material m) {
        int n = 0;
        for (ItemStack s : p.getInventory().getContents()) {
            if (s != null && s.getType() == m) {
                n += s.getAmount();
            }
        }
        return n;
    }

    @Test
    void aRelicCanOnlyBeWonOnceEvenWhenManyAskAtTheSameMoment() throws Exception {
        service.store().bindRelic("crown", "world", 1, 2, 3, 0).join();
        int threads = 12;
        AtomicInteger wins = new AtomicInteger();
        List<Thread> list = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            UUID who = UUID.randomUUID();
            Thread t = new Thread(() -> {
                if (service.store().claimRelic("crown", who, "p").join()) {
                    wins.incrementAndGet();
                }
            });
            list.add(t);
        }
        list.forEach(Thread::start);
        for (Thread t : list) {
            t.join();
        }
        assertEquals(1, wins.get(), "exactly one claim wins");
        assertTrue(service.store().releaseRelic("crown").join() > 0);
        assertTrue(service.store().claimRelic("crown", UUID.randomUUID(), "later").join(), "a released relic can be claimed again");
    }

    @Test
    void clickingTheRelicBlockGivesItToTheFirstPlayerOnly() {
        PlayerMock a = join("Ada");
        PlayerMock b = join("Bo");
        service.bind("shrine_lantern", "world", 40, 65, 40, 0).join();
        world.getBlockAt(40, 65, 40).setType(Material.ENCHANTING_TABLE);
        click(a, 40, 65, 40);
        settle();
        settle();
        assertEquals(1, count(a, Material.LANTERN), "Ada got the relic");
        assertTrue(service.has(a.getUniqueId(), "relic:shrine_lantern"));
        click(b, 40, 65, 40);
        settle();
        settle();
        assertEquals(0, count(b, Material.LANTERN), "Bo came too late");
        assertEquals(a.getUniqueId(), service.relics().get(0).row().claimedBy());
        // the relic item carries its id
        ItemStack held = null;
        for (ItemStack s : a.getInventory().getContents()) {
            if (s != null && s.getType() == Material.LANTERN) {
                held = s;
            }
        }
        assertEquals("shrine_lantern", service.relicIdOf(held));
    }

    private void click(PlayerMock p, int x, int y, int z) {
        var block = world.getBlockAt(x, y, z);
        PlayerInteractEvent e = new PlayerInteractEvent(p, Action.RIGHT_CLICK_BLOCK, p.getInventory().getItemInMainHand(), block, BlockFace.UP, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(e);
    }

    @Test
    void structuresMakeDiscoveriesAndBindRelicsAndUndoUnbindsThem() throws Exception {
        PlayerMock a = join("Ada");
        PlaceResult r = await(structures.place("old_shrine", new Location(world, 900, 64, 900), PlaceOptions.defaults()));
        assertTrue(r.ok(), r.detail());
        settle();
        var state = service.relics().get(0);
        assertTrue(state.bound(), "the relic is bound to the new shrine");
        assertEquals(904, state.row().x());
        assertEquals(67, state.row().y());
        a.teleport(new Location(world, 904, 67, 906));
        service.check(a);
        settle();
        assertTrue(service.has(a.getUniqueId(), "structure:old_shrine"));
        assertTrue(service.has(a.getUniqueId(), "poi:old_shrine:altar"));
        assertTrue(await(structures.undo(r.placementId())));
        settle();
        assertFalse(service.relics().get(0).bound(), "an unclaimed relic goes with its structure");
    }

    @Test
    void treasureMapPointsToAStructureAndPaysOnArrival() {
        PlayerMock a = join("Ada");
        assertNull(plugin.maps().randomMap(), "no structure stands yet");
        PlaceResult r = await(structures.place("wanderer_camp", new Location(world, 600, 64, 600), PlaceOptions.defaults()));
        assertTrue(r.ok(), r.detail());
        ItemStack map = plugin.maps().randomMap();
        assertNotNull(map);
        a.getInventory().addItem(map);
        assertTrue(plugin.maps().start(a, plugin.maps().targetOf(map), plugin.messages()));
        a.teleport(new Location(world, 604, 64, 604));
        int before = count(a, Material.GOLD_INGOT);
        plugin.maps().tick(plugin.messages());
        settle();
        assertEquals(before + 6, count(a, Material.GOLD_INGOT), "the reward arrived");
        assertNull(plugin.maps().trackingOf(a.getUniqueId()));
        assertFalse(a.getInventory().contains(Material.PAPER), "the map is used up");
    }

    @Test
    void menusOpenAndHideWhatIsNotFound() {
        PlayerMock a = join("Ada");
        service.discover(a, "biome:plains", null);
        settle();
        new dev.nexus.exploration.menu.CodexMenu(plugin).open(a);
        assertNotNull(a.getOpenInventory().getTopInventory());
        new dev.nexus.exploration.menu.PageMenu(plugin, "overworld").open(a);
        var inv = a.getOpenInventory().getTopInventory();
        long missing = java.util.Arrays.stream(inv.getContents()).filter(i -> i != null && i.getType() == Material.GRAY_DYE).count();
        long found = java.util.Arrays.stream(inv.getContents()).filter(i -> i != null && i.getType() == Material.LIME_DYE).count();
        assertEquals(1, found);
        assertEquals(service.catalog().page("overworld").entries().size() - 1, missing);
        new dev.nexus.exploration.menu.AtlasMenu(plugin).open(a);
        new dev.nexus.exploration.menu.RelicsMenu(plugin).open(a);
    }

    @Test
    void invalidKeysAreRejected() {
        PlayerMock a = join("Ada");
        assertThrows(IllegalArgumentException.class, () -> service.discover(a, "x", null));
        assertThrows(IllegalArgumentException.class, () -> service.discover(a, "has space", null));
    }
}
