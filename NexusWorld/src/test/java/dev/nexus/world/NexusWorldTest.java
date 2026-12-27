package dev.nexus.world;

import dev.nexus.core.NexusCore;
import dev.nexus.world.region.Region;
import dev.nexus.world.region.RegionFlag;
import dev.nexus.world.region.RegionManager;
import dev.nexus.world.region.Shape;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusWorldTest {

    private ServerMock server;
    private NexusWorld plugin;
    private World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusWorld.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private Region region(String id, int size) {
        assertEquals(RegionManager.Result.OK, plugin.regions().create(id, "world", Shape.Cuboid.of(0, 0, 0, size, 20, size), "test"));
        return plugin.regions().get("world", id).orElseThrow();
    }

    @Test
    void regionsAreFoundByLocationAndFlagsDecide() {
        Region spawn = region("spawn", 10);
        PlayerMock p = server.addPlayer("Visitor");
        Location inside = new Location(world, 5, 5, 5);
        Location outside = new Location(world, 50, 5, 50);
        assertEquals(1, plugin.regions().at(inside).size());
        assertTrue(plugin.regions().at(outside).isEmpty());
        plugin.regions().setFlag(spawn, RegionFlag.PVP, false);
        assertFalse(plugin.regions().allows(inside, RegionFlag.PVP, p));
        assertTrue(plugin.regions().allows(outside, RegionFlag.PVP, p), "no region means the flag's default for the world");
    }

    @Test
    void theContainerFlagCoversStations() {
        Region market = region("market", 10);
        PlayerMock p = server.addPlayer("Visitor");
        var block = world.getBlockAt(5, 5, 5);
        assertTrue(new dev.nexus.core.event.StationUseEvent(p, block).callEvent());
        plugin.regions().setFlag(market, RegionFlag.CONTAINERS, false);
        assertFalse(new dev.nexus.core.event.StationUseEvent(p, block).callEvent());
    }

    @Test
    void duplicateAndInvalidIdsAreRejected() {
        region("a", 5);
        assertEquals(RegionManager.Result.EXISTS, plugin.regions().create("a", "world", Shape.Cuboid.of(0, 0, 0, 1, 1, 1), "t"));
        assertEquals(RegionManager.Result.INVALID_ID, plugin.regions().create("bad id!", "world", Shape.Cuboid.of(0, 0, 0, 1, 1, 1), "t"));
    }

    @Test
    void parentCyclesAreRefusedAndRemovingFreesTheId() {
        Region a = region("a", 5);
        Region b = region("b", 5);
        assertEquals(RegionManager.Result.OK, plugin.regions().setParent(b, a));
        assertEquals(RegionManager.Result.CYCLE, plugin.regions().setParent(a, b));
        assertEquals(RegionManager.Result.OK, plugin.regions().remove(b));
        assertFalse(plugin.regions().exists("world", "b"));
        region("b", 3);
    }

    @Test
    void higherPriorityRegionWinsTheFlag() {
        Region big = region("big", 20);
        Region small = region("small", 5);
        plugin.regions().setFlag(big, RegionFlag.BUILD, false);
        plugin.regions().setFlag(small, RegionFlag.BUILD, true);
        plugin.regions().setPriority(small, 10);
        PlayerMock p = server.addPlayer("Builder");
        assertTrue(plugin.regions().allows(new Location(world, 2, 5, 2), RegionFlag.BUILD, p));
        assertFalse(plugin.regions().allows(new Location(world, 15, 5, 15), RegionFlag.BUILD, p));
    }

    @Test
    void shapesContainTheirBlocks() {
        Shape box = Shape.Cuboid.of(0, 0, 0, 3, 3, 3);
        assertTrue(box.contains(3, 3, 3));
        assertFalse(box.contains(4, 0, 0));
        assertEquals(64, box.volume());
    }
}
