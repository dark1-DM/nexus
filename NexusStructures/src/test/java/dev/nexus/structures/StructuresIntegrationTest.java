package dev.nexus.structures;

import dev.nexus.claims.ChunkPos;
import dev.nexus.claims.ClaimService;
import dev.nexus.core.NexusCore;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Container;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/** The same plugin with NexusClaims, NexusLoot and NexusMobs loaded, so the hooks are used. */
@Timeout(120)
class StructuresIntegrationTest {

    private ServerMock server;
    private NexusCore core;
    private NexusStructures plugin;
    private StructureService service;
    private World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        MockBukkit.load(dev.nexus.loot.NexusLoot.class);
        MockBukkit.load(dev.nexus.mobs.NexusMobs.class);
        MockBukkit.load(dev.nexus.claims.NexusClaims.class);
        plugin = MockBukkit.load(NexusStructures.class);
        service = plugin.service();
        server.getScheduler().performTicks(3);
        core.database().awaitQueued(5000);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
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
    void claimedLandIsNeverBuiltOver() {
        ClaimService claims = ((dev.nexus.claims.NexusClaims) server.getPluginManager().getPlugin("NexusClaims")).claims();
        assertNotNull(claims);
        assertTrue(claims.claimFor(UUID.randomUUID(), "Owner", new ChunkPos("world", 10, 10)).success());
        PlaceResult r = await(service.place("ruined_watchtower", new Location(world, 10 * 16 + 2, 64, 10 * 16 + 2), PlaceOptions.defaults().forced(true)));
        assertEquals(PlaceResult.Status.CLAIMED, r.status(), "forcing does not get past a claim");
        assertEquals(Material.AIR, world.getBlockAt(10 * 16 + 2, 64, 10 * 16 + 2).getType());
        assertTrue(await(service.place("ruined_watchtower", new Location(world, 40 * 16, 64, 40 * 16), PlaceOptions.defaults())).ok());
    }

    @Test
    void lootChestsAreFilledAndTablesAreRegistered() {
        var loot = server.getServicesManager().load(dev.nexus.loot.LootService.class);
        assertNotNull(loot.table("structures-common"));
        assertNotNull(loot.table("structures-shrine"));
        PlaceResult r = await(service.place("ruined_watchtower", new Location(world, 500, 64, 500), PlaceOptions.defaults()));
        assertTrue(r.ok(), r.detail());
        Placement p = service.placement(r.placementId()).orElseThrow();
        var meta = service.templates().get("ruined_watchtower").meta();
        var lp = meta.loot().get(0);
        Transform t = StructureService.transformOf(service.templates().get("ruined_watchtower").template(), p);
        var block = world.getBlockAt(p.x() + t.x(lp.x(), lp.z()), p.y() + lp.y(), p.z() + t.z(lp.x(), lp.z()));
        assertEquals(Material.CHEST, block.getType());
        if (block.getState() instanceof Container c) {
            assertTrue(java.util.Arrays.stream(c.getInventory().getContents()).anyMatch(i -> i != null && !i.getType().isAir()), "the chest has items");
        }
        // undo removes the structure and the loot goes with the blocks
        assertTrue(await(service.undo(p.id())));
        assertEquals(Material.AIR, block.getType());
    }

    @Test
    void regenerationRestoresBlocksPlayersBrokeAndRefillsChests() {
        PlaceResult r = await(service.place("ruined_watchtower", new Location(world, 800, 64, 800), PlaceOptions.defaults()));
        assertTrue(r.ok(), r.detail());
        Placement p = service.placement(r.placementId()).orElseThrow();
        assertTrue(core.database().awaitQueued(5000));
        int journalBefore = service.store().journalSize(p.id()).join();
        world.getBlockAt(p.x(), p.y(), p.z()).setType(Material.AIR);
        assertTrue(service.regen(p.id()));
        assertFalse(service.regen(p.id()), "a second request while one is queued is refused");
        for (int i = 0; i < 60; i++) {
            core.database().awaitQueued(5000);
            server.getScheduler().performTicks(1);
        }
        assertEquals(Material.STONE_BRICKS, world.getBlockAt(p.x(), p.y(), p.z()).getType());
        assertEquals(journalBefore, service.store().journalSize(p.id()).join(), "a regeneration adds nothing to the journal, so undo still goes back to the original ground");
    }

    @Test
    void shrineGetsAProtectedRegionOnlyWhenARegionProviderExists() {
        PlaceResult r = await(service.place("old_shrine", new Location(world, 900, 64, 900), PlaceOptions.defaults()));
        assertTrue(r.ok(), r.detail());
        assertEquals("", service.placement(r.placementId()).orElseThrow().region(), "no NexusWorld here, so no region is recorded");
    }

    @Test
    void forgettingAWorldDropsItsPlacementsAndLeavesOthers() {
        PlaceResult here = await(service.place("ruined_watchtower", new Location(world, 600, 64, 600), PlaceOptions.defaults()));
        assertTrue(here.ok(), here.detail());
        World other = server.addSimpleWorld("dungeon_1");
        PlaceResult there = await(service.place("ruined_watchtower", new Location(other, 20, 64, 20), PlaceOptions.defaults()));
        assertTrue(there.ok(), there.detail());
        assertEquals(1, service.forgetWorld("dungeon_1"));
        assertTrue(service.placement(there.placementId()).isEmpty());
        assertTrue(service.placement(here.placementId()).isPresent());
        assertEquals(0, service.forgetWorld("dungeon_1"), "a second call finds nothing");
        assertEquals(0, service.forgetWorld("no_such_world"));
    }
}
