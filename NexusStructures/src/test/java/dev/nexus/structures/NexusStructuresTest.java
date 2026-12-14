package dev.nexus.structures;

import dev.nexus.core.NexusCore;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusStructuresTest {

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
        plugin = MockBukkit.load(NexusStructures.class);
        service = plugin.service();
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
    }

    /** Runs ticks until the future is done, letting database work finish in between. */
    private <T> T await(CompletableFuture<T> f) {
        for (int i = 0; i < 400 && !f.isDone(); i++) {
            core.database().awaitQueued(5000);
            server.getScheduler().performTicks(1);
        }
        assertTrue(f.isDone(), "the job did not finish");
        try {
            return f.get(1, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    private Template tower() {
        Template.Builder b = new Template.Builder(3, 3, 5);
        b.fill(0, 0, 0, 2, 0, 4, "minecraft:stone_bricks");
        b.set(0, 1, 0, "minecraft:oak_log").set(2, 2, 4, "minecraft:glowstone");
        b.set(1, 1, 2, "minecraft:stone_brick_stairs[facing=north,half=bottom]");
        return b.build();
    }

    private void save(String id, Template t, TemplateMeta meta) throws IOException {
        service.templates().save(id, t, meta);
    }

    @Test
    void templateRoundTripsAndRefusesOversizedHeaders() throws IOException {
        Template t = tower();
        Template back = Template.decode(t.encode(), 1000);
        assertEquals(3, back.sizeX());
        assertEquals(5, back.sizeZ());
        assertEquals("minecraft:glowstone", back.stateAt(2, 2, 4));
        assertEquals(t.solidCount(), back.solidCount());
        assertThrows(IOException.class, () -> Template.decode(t.encode(), 10), "a template over the volume limit is not read");
        byte[] junk = {1, 2, 3, 4, 5};
        assertThrows(IOException.class, () -> Template.decode(junk, 1000));
    }

    @Test
    void transformTurnsCellsWithoutLosingAny() {
        for (int rotation = 0; rotation < 360; rotation += 90) {
            for (int mirror = 0; mirror < 4; mirror++) {
                Transform t = new Transform(rotation, (mirror & 1) != 0, (mirror & 2) != 0, 3, 5);
                java.util.Set<String> seen = new java.util.HashSet<>();
                for (int x = 0; x < 3; x++) {
                    for (int z = 0; z < 5; z++) {
                        int tx = t.x(x, z);
                        int tz = t.z(x, z);
                        assertTrue(tx >= 0 && tx < t.width() && tz >= 0 && tz < t.depth(), "inside the footprint for " + rotation + "/" + mirror);
                        assertTrue(seen.add(tx + "," + tz), "no two cells land on the same spot");
                    }
                }
            }
        }
        Transform clockwise = new Transform(90, false, false, 3, 5);
        assertEquals(5, clockwise.width());
        assertEquals(3, clockwise.depth());
        assertEquals(1, clockwise.facing(0), "north turns to east");
        assertEquals(0, new Transform(180, false, false, 3, 5).facing(2), "south turns to north");
        assertEquals(2, new Transform(0, false, true, 3, 5).facing(0), "a north-south mirror swaps north and south");
        assertEquals(1, new Transform(0, false, true, 3, 5).facing(1), "and leaves east alone");
    }

    @Test
    void placementWritesBlocksAndUndoPutsTheOldOnesBack() throws IOException {
        save("tower", tower(), TemplateMeta.defaults("tower"));
        world.getBlockAt(10, 64, 10).setType(Material.DIRT);
        PlaceResult r = await(service.place("tower", new Location(world, 10, 64, 10), PlaceOptions.defaults()));
        assertTrue(r.ok(), r.status() + " " + r.detail());
        assertEquals(Material.STONE_BRICKS, world.getBlockAt(10, 64, 10).getType());
        assertEquals(Material.OAK_LOG, world.getBlockAt(10, 65, 10).getType());
        assertEquals(Material.GLOWSTONE, world.getBlockAt(12, 66, 14).getType());
        Placement p = service.placement(r.placementId()).orElseThrow();
        assertEquals(Placement.PLACED, p.state());
        assertTrue(p.blocks() > 0);
        assertTrue(core.database().awaitQueued(5000));
        assertTrue(service.store().journalSize(p.id()).join() > 0, "the journal holds the replaced blocks");
        assertTrue(await(service.undo(p.id())));
        assertEquals(Material.DIRT, world.getBlockAt(10, 64, 10).getType(), "the dirt block is back");
        assertEquals(Material.AIR, world.getBlockAt(10, 65, 10).getType());
        assertTrue(service.placement(p.id()).isEmpty());
        assertTrue(core.database().awaitQueued(5000));
        assertEquals(0, service.store().journalSize(p.id()).join(), "the journal is cleared after an undo");
    }

    @Test
    void rotationMovesBlocksTheWayTheTransformSays() throws IOException {
        save("tower", tower(), TemplateMeta.defaults("tower"));
        PlaceResult r = await(service.place("tower", new Location(world, 0, 64, 0), PlaceOptions.defaults().rotated(90)));
        assertTrue(r.ok(), r.detail());
        Placement p = service.placement(r.placementId()).orElseThrow();
        assertEquals(5, p.width());
        assertEquals(3, p.depth());
        // the glowstone was at x=2,z=4 in the template: clockwise 90 puts it at (sizeZ-1-z, x) = (0, 2)
        assertEquals(Material.GLOWSTONE, world.getBlockAt(0, 66, 2).getType());
        assertEquals(Material.OAK_LOG, world.getBlockAt(4, 65, 0).getType(), "the log at 0,0 goes to (sizeZ-1, 0)");
    }

    @Test
    void sliceBudgetSpreadsAPlacementOverSeveralTicks() throws IOException {
        plugin.settingsFile().set("blocks-per-tick", 100);
        service.update(StructureSettings.from(plugin.settingsFile()));
        Template.Builder b = new Template.Builder(10, 10, 10);
        b.fill(0, 0, 0, 9, 9, 9, "minecraft:stone");
        save("block", b.build(), TemplateMeta.defaults("block"));
        CompletableFuture<PlaceResult> f = service.place("block", new Location(world, 0, 64, 0), PlaceOptions.defaults());
        int ticks = 0;
        while (!f.isDone() && ticks < 400) {
            core.database().awaitQueued(5000);
            server.getScheduler().performTicks(1);
            ticks++;
        }
        assertTrue(f.isDone());
        assertTrue(ticks >= 10, "1000 blocks at 100 per slice need at least 10 ticks, took " + ticks);
        assertEquals(Material.STONE, world.getBlockAt(9, 73, 9).getType());
    }

    @Test
    void refusesOverlapQueueOverflowAndOversizedTemplates() throws IOException {
        save("tower", tower(), TemplateMeta.defaults("tower"));
        assertTrue(await(service.place("tower", new Location(world, 0, 64, 0), PlaceOptions.defaults())).ok());
        PlaceResult overlap = await(service.place("tower", new Location(world, 1, 64, 1), PlaceOptions.defaults()));
        assertEquals(PlaceResult.Status.OVERLAP, overlap.status());
        assertEquals(PlaceResult.Status.UNKNOWN_TEMPLATE, await(service.place("nope", new Location(world, 0, 64, 0), PlaceOptions.defaults())).status());
        plugin.settingsFile().set("max-volume", 1000);
        service.update(StructureSettings.from(plugin.settingsFile()));
        Template.Builder big = new Template.Builder(20, 20, 20);
        big.set(0, 0, 0, "minecraft:stone");
        save("big", big.build(), TemplateMeta.defaults("big"));
        assertEquals(PlaceResult.Status.TOO_BIG, await(service.place("big", new Location(world, 50, 64, 50), PlaceOptions.defaults())).status());
    }

    @Test
    void deniedBlocksAreNeverPlaced() throws IOException {
        Template.Builder b = new Template.Builder(2, 1, 1);
        b.set(0, 0, 0, "minecraft:spawner").set(1, 0, 0, "minecraft:command_block[facing=north]");
        save("trap", b.build(), TemplateMeta.defaults("trap"));
        assertTrue(await(service.place("trap", new Location(world, 0, 64, 0), PlaceOptions.defaults())).ok());
        assertEquals(Material.AIR, world.getBlockAt(0, 64, 0).getType());
        assertEquals(Material.AIR, world.getBlockAt(1, 64, 0).getType());
    }

    @Test
    void crashRecoveryRollsBackAHalfPlacedStructure() throws IOException {
        // What a crash leaves: a PLACING row, the journal of the slices written so far and some blocks already changed.
        world.getBlockAt(5, 64, 5).setType(Material.DIRT);
        world.getBlockAt(6, 64, 5).setType(Material.SAND);
        Placement row = new Placement(0, "tower", "world", 5, 64, 5, 0, 0, 3, 3, 5, Placement.PLACING, "command", "", System.currentTimeMillis(), 0, 0, "");
        Placement stored = service.store().insert(row).join();
        service.store().appendJournal(stored.id(), 0, Journal.encode(List.of(
                new Journal.Entry(5, 64, 5, "minecraft:dirt"), new Journal.Entry(6, 64, 5, "minecraft:sand")))).join();
        world.getBlockAt(5, 64, 5).setType(Material.STONE_BRICKS);
        world.getBlockAt(6, 64, 5).setType(Material.STONE_BRICKS);
        assertTrue(core.database().awaitQueued(5000));
        service.start().join();
        for (int i = 0; i < 30; i++) {
            core.database().awaitQueued(5000);
            server.getScheduler().performTicks(1);
        }
        assertEquals(Material.DIRT, world.getBlockAt(5, 64, 5).getType());
        assertEquals(Material.SAND, world.getBlockAt(6, 64, 5).getType());
        assertTrue(service.placement(stored.id()).isEmpty(), "the record is gone after the rollback");
    }

    @Test
    void pointsOfInterestAreCreatedTurnedAndRemoved() throws IOException {
        TemplateMeta meta = new TemplateMeta("Tower", "", "ruin", Material.STONE_BRICKS, true, 0,
                TemplateMeta.defaults("x").natural(), java.util.Map.of(), "", "", 0, List.of(), List.of(),
                List.of(new TemplateMeta.PoiDef("relic", "Relic niche", 2, 2, 4, 5, true)),
                List.of(new TemplateMeta.Connector(0, 1, 0, "north")));
        save("tower", tower(), meta);
        PlaceResult r = await(service.place("tower", new Location(world, 100, 64, 100), PlaceOptions.defaults().rotated(90)));
        assertTrue(r.ok(), r.detail());
        Location near = new Location(world, 102, 65, 101);
        assertTrue(service.poiNear(near, 20).stream().anyMatch(p -> p.key().equals("structure:tower")));
        assertTrue(service.poiNear(near, 20).stream().noneMatch(p -> p.key().equals("poi:tower:relic")), "hidden points are not listed to players");
        Poi relic = service.poiNear(near, 20, true).stream().filter(p -> p.key().equals("poi:tower:relic")).findFirst().orElseThrow();
        assertEquals(100 + 0 + 0.5, relic.x(), 0.01, "x=2,z=4 turned clockwise lands at x offset sizeZ-1-4 = 0");
        assertEquals(100 + 2 + 0.5, relic.z(), 0.01);
        var connectors = service.connectorsOf(r.placementId());
        assertEquals(1, connectors.size());
        assertEquals("east", connectors.get(0).facing(), "a north door turned 90 degrees clockwise faces east");
        assertTrue(await(service.undo(r.placementId())));
        assertTrue(service.poiNear(near, 20, true).isEmpty());
    }

    @Test
    void recorderCapturesABuildAndReplacesContainersWithLootPoints() throws IOException {
        for (int x = 0; x < 4; x++) {
            for (int z = 0; z < 4; z++) {
                world.getBlockAt(200 + x, 64, 200 + z).setType(Material.COBBLESTONE);
            }
        }
        world.getBlockAt(201, 65, 201).setType(Material.CHEST);
        world.getBlockAt(202, 65, 202).setType(Material.SPAWNER);
        CompletableFuture<Recorder.Result> f = plugin.recorder().record("camp2", new Location(world, 200, 64, 200), new Location(world, 203, 66, 203), null, "Camp");
        Recorder.Result result = await(f);
        assertTrue(result.ok(), result.reason());
        assertEquals(1, result.lootPoints());
        assertEquals(1, result.skipped(), "the spawner is left out");
        TemplateLibrary.Loaded l = service.templates().get("camp2");
        assertEquals("minecraft:cobblestone", l.template().stateAt(0, 0, 0));
        assertEquals(1, l.meta().loot().size());
        assertEquals(1, l.meta().loot().get(0).x());
        assertEquals(1, l.meta().loot().get(0).y());
        assertFalse(l.template().palette().stream().anyMatch(s -> s.contains("spawner")));
        // a second library read finds it again from disk
        service.templates().reload(100000);
        assertNotNull(service.templates().get("camp2"));
        assertEquals(PlaceResult.Status.OK, await(service.place("camp2", new Location(world, 300, 64, 300), PlaceOptions.defaults())).status());
        assertEquals(Material.COBBLESTONE, world.getBlockAt(300, 64, 300).getType());
    }

    @Test
    void naturalDecisionDependsOnlyOnSeedAndChunk() throws IOException {
        TemplateMeta.Natural always = new TemplateMeta.Natural(true, 1.0, 1, List.of(), List.of(), 0, 0, 100, 5);
        save("tower", tower(), new TemplateMeta("Tower", "", "ruin", Material.STONE_BRICKS, true, 0, always, java.util.Map.of(), "", "", 0, List.of(), List.of(), List.of(), List.of()));
        NaturalGenerator.Decision a = plugin.natural().decide(world, 12, -7);
        NaturalGenerator.Decision b = plugin.natural().decide(world, 12, -7);
        assertTrue(a.chosen());
        assertEquals(a.rotation(), b.rotation());
        assertEquals(a.mirror(), b.mirror());
        service.templates().delete("tower");
        assertFalse(plugin.natural().decide(world, 12, -7).chosen(), "nothing to place without a natural template");
    }

    @Test
    void sampleTemplatesLoadAndAllPaletteEntriesAreValidBlockData() {
        assertEquals(4, service.templates().size());
        for (TemplateLibrary.Loaded l : service.templates().all()) {
            for (String s : l.template().palette()) {
                if (!Template.SKIP.equals(s)) {
                    String name = s.contains("[") ? s.substring(0, s.indexOf('[')) : s;
                    assertNotNull(Material.matchMaterial(name), s);
                    assertTrue(!s.contains("[") || s.endsWith("]"), s);
                }
            }
        }
        assertFalse(service.templates().get("crypt_room").meta().connectors().isEmpty());
        assertTrue(service.templates().get("old_shrine").meta().protect().containsKey("build"));
    }
}
