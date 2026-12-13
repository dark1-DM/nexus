package dev.nexus.portals;

import dev.nexus.core.NexusCore;
import dev.nexus.spawn.NexusSpawn;
import org.bukkit.Location;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/** Portals together with the real NexusSpawn plugin: spawn names, world spawns and the destination types that need them. */
@Timeout(120)
class PortalsWithSpawnTest {

    private ServerMock server;
    private NexusCore core;
    private NexusPortals plugin;
    private NexusSpawn spawn;
    private org.bukkit.World world;
    private org.bukkit.World nether;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        nether = server.addSimpleWorld("nether");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        spawn = MockBukkit.load(NexusSpawn.class);
        plugin = MockBukkit.load(NexusPortals.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        core.teleports().setExecutor((p, l) -> {
            p.teleport(l);
            return CompletableFuture.completedFuture(true);
        });
        server.getScheduler().performTicks(2);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(3);
    }

    @Test
    void portalsSeeTheSpawnsOfNexusSpawn() {
        assertTrue(plugin.spawnAvailable());
        spawn.spawns().set("lobby", new Location(nether, 50, 70, 50), "", 0);
        settle();
        assertTrue(plugin.spawnNames().contains("lobby"));
    }

    @Test
    void aSpawnDestinationSendsThePlayerToThatSpawn() {
        spawn.spawns().set("lobby", new Location(nether, 50, 70, 50), "", 0);
        settle();
        var portals = plugin.portals();
        assertEquals(PortalService.Result.OK, portals.create("gate", "world", new int[]{10, 64, 10, 12, 66, 12}));
        portals.setDestination("gate", Destination.spawn("lobby"));
        portals.setSafeCheck("gate", false);
        PlayerMock p = server.addPlayer("Alice");
        p.teleport(new Location(world, 8, 65, 11));
        settle();
        p.simulatePlayerMove(new Location(world, 11, 65, 11));
        settle();
        assertEquals("nether", p.getWorld().getName());
        assertEquals(50, p.getLocation().getBlockX());
    }

    @Test
    void aWorldDestinationUsesTheSpawnLinkedToThatWorld() {
        spawn.spawns().set("nether-hub", new Location(nether, 70, 70, 70), "", 0);
        spawn.spawns().setWorldSpawn("nether", "nether-hub");
        settle();
        var portals = plugin.portals();
        portals.create("gate", "world", new int[]{10, 64, 10, 12, 66, 12});
        portals.setDestination("gate", Destination.world("nether"));
        portals.setSafeCheck("gate", false);
        PlayerMock p = server.addPlayer("Alice");
        p.teleport(new Location(world, 8, 65, 11));
        settle();
        p.simulatePlayerMove(new Location(world, 11, 65, 11));
        settle();
        assertEquals("nether", p.getWorld().getName());
        assertEquals(70, p.getLocation().getBlockX());
    }

    @Test
    void aMissingSpawnLeavesThePlayerWhereTheyAre() {
        var portals = plugin.portals();
        portals.create("gate", "world", new int[]{10, 64, 10, 12, 66, 12});
        portals.setDestination("gate", Destination.spawn("gone"));
        portals.setSafeCheck("gate", false);
        PlayerMock p = server.addPlayer("Alice");
        p.teleport(new Location(world, 8, 65, 11));
        settle();
        p.simulatePlayerMove(new Location(world, 11, 65, 11));
        settle();
        assertEquals("world", p.getWorld().getName());
    }
}
