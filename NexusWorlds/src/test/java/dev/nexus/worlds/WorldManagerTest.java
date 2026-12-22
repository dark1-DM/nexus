package dev.nexus.worlds;

import dev.nexus.core.NexusCore;
import org.bukkit.Difficulty;
import org.bukkit.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** The manager on MockBukkit worlds with real folders. Delete and regenerate really zip and remove files here. */
@Timeout(60)
class WorldManagerTest {

    private ServerMock server;
    private NexusCore core;
    private WorldStore store;
    private FakeWorlds access;
    private WorldManager mgr;
    private AtomicLong clock;
    @TempDir
    Path tmp;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        core.teleports().setExecutor((p, loc) -> CompletableFuture.completedFuture(p.teleport(loc)));
        store = new WorldStore(core.database());
        access = new FakeWorlds(Files.createDirectories(tmp.resolve("levels")));
        clock = new AtomicLong(1_798_000_000_000L);
        mgr = manager(new WorldSettings("test", 3, java.util.List.of("nxi_"), Difficulty.NORMAL, true, true, true, 20, false, 0, 2, 0L, 30, ""));
    }

    private WorldManager manager(WorldSettings s) throws Exception {
        return new WorldManager(java.util.logging.Logger.getLogger("test"), store, access, core.teleports(), s, tmp.resolve("backups"),
                Runnable::run, Runnable::run, clock::get);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    /** Teleport results arrive on the next scheduler tick, so tick until the future is done. */
    private <T> T await(CompletableFuture<T> f) {
        for (int i = 0; i < 50 && !f.isDone(); i++) {
            server.getScheduler().performOneTick();
        }
        return f.getNow(null);
    }

    private static WorldSpec spec(String name) {
        return new WorldSpec(name, World.Environment.NORMAL, WorldKind.FLAT, 11L, Difficulty.HARD, false);
    }

    @Test
    void createMakesALoadedWorldWithItsSettingsAndKeepsItInTheDatabase() throws Exception {
        Result r = mgr.create(spec("mining"), "tester");
        assertTrue(r.ok(), r.toString());
        World w = server.getWorld("mining");
        assertNotNull(w);
        assertEquals(Difficulty.HARD, w.getDifficulty());
        var saved = store.find(mgr.settings().serverId(), "mining").orElseThrow();
        assertEquals(WorldKind.FLAT, saved.spec().kind());
        assertEquals(11L, saved.spec().seed());
        assertEquals("tester", saved.createdBy());
        assertTrue(saved.autoload());
        assertTrue(Files.isDirectory(access.folder("mining")));
    }

    @Test
    void aRandomSeedIsRecordedSoTheWorldCanBeRebuiltTheSameWay() throws Exception {
        mgr.create(new WorldSpec("rand", World.Environment.NORMAL, WorldKind.NORMAL, null, Difficulty.NORMAL, true), "t");
        assertNotNull(mgr.managed("rand").orElseThrow().spec().seed());
    }

    @Test
    void createRefusesBadReservedTakenAndExcessNames() {
        assertEquals("bad-name", mgr.create(spec("Bad Name"), "t").key());
        assertEquals("reserved-name", mgr.create(spec("nxi_abc123"), "t").key());
        assertEquals("name-taken", mgr.create(spec("world"), "t").key(), "a server world");
        assertTrue(mgr.create(spec("one1"), "t").ok());
        assertEquals("name-taken", mgr.create(spec("one1"), "t").key());
        assertTrue(mgr.create(spec("two2"), "t").ok());
        assertTrue(mgr.create(spec("three"), "t").ok());
        assertEquals("too-many", mgr.create(spec("four"), "t").key());
        assertNull(server.getWorld("four"));
    }

    @Test
    void createRefusesAFolderThatAlreadyExists() throws Exception {
        Files.createDirectories(access.folder("leftover"));
        assertEquals("name-taken", mgr.create(spec("leftover"), "t").key());
        assertNull(server.getWorld("leftover"));
    }

    @Test
    void settingsChangeTheLiveWorldAndSurviveARestart() throws Exception {
        mgr.create(spec("mining"), "t");
        assertTrue(mgr.setDifficulty("mining", Difficulty.PEACEFUL).ok());
        assertTrue(mgr.setPvp("mining", false).ok());
        assertTrue(mgr.setAutoload("mining", false).ok());
        World w = server.getWorld("mining");
        assertEquals(Difficulty.PEACEFUL, w.getDifficulty());
        assertFalse(w.getPVP());
        WorldManager afterRestart = manager(mgr.settings());
        ManagedWorld m = afterRestart.managed("mining").orElseThrow();
        assertEquals(Difficulty.PEACEFUL, m.spec().difficulty());
        assertFalse(m.pvp());
        assertFalse(m.autoload());
    }

    @Test
    void serverWorldsCannotBeChanged() throws Exception {
        assertEquals("not-managed", mgr.setDifficulty("world", Difficulty.PEACEFUL).key());
        assertEquals("not-managed", mgr.setPvp("world", false).key());
        assertEquals("not-managed", mgr.load("world").key());
        assertEquals("not-managed", await(mgr.unload("world")).key());
        assertEquals("not-managed", await(mgr.delete("world")).key());
        assertEquals("not-managed", await(mgr.regenerate("world", null)).key());
        assertNotNull(server.getWorld("world"));
    }

    @Test
    void unloadMovesPlayersOutAndLoadBringsTheWorldBack() throws Exception {
        mgr.create(spec("mining"), "t");
        PlayerMock p = server.addPlayer("Anna");
        p.teleport(server.getWorld("mining").getSpawnLocation());
        assertEquals("mining", p.getWorld().getName());
        assertTrue(await(mgr.unload("mining")).ok());
        assertNull(server.getWorld("mining"));
        assertEquals("world", p.getWorld().getName());
        assertTrue(Files.isDirectory(access.folder("mining")), "unloading keeps the files");
        assertTrue(mgr.load("mining").ok());
        assertNotNull(server.getWorld("mining"));
        assertEquals(Difficulty.HARD, server.getWorld("mining").getDifficulty());
    }

    @Test
    void unloadStopsWhenTheServerRefuses() throws Exception {
        mgr.create(spec("mining"), "t");
        access.refuseUnload = true;
        assertEquals("unload-failed", await(mgr.unload("mining")).key());
        assertNotNull(server.getWorld("mining"));
        assertFalse(mgr.busyCount() > 0, "the world is not stuck as busy");
    }

    @Test
    void deleteKeepsAVerifiedBackupThenRemovesWorldFolderAndRow() throws Exception {
        mgr.create(spec("mining"), "t");
        PlayerMock p = server.addPlayer("Anna");
        p.teleport(server.getWorld("mining").getSpawnLocation());
        Result r = await(mgr.delete("mining"));
        assertTrue(r.ok(), r.toString());
        assertEquals("deleted", r.key());
        assertEquals("world", p.getWorld().getName(), "players are moved out first");
        assertNull(server.getWorld("mining"));
        assertFalse(Files.exists(access.folder("mining")));
        assertTrue(mgr.managed("mining").isEmpty());
        assertTrue(store.find(mgr.settings().serverId(), "mining").isEmpty());
        Path zip = tmp.resolve("backups").resolve(r.detail());
        assertTrue(Files.isRegularFile(zip));
        try (var z = new java.util.zip.ZipFile(zip.toFile())) {
            assertNotNull(z.getEntry("level.dat"));
            assertNotNull(z.getEntry("region/r.0.0.mca"));
        }
    }

    @Test
    void deleteLeavesTheWorldAloneWhenNoBackupCanBeMade() throws Exception {
        mgr.create(spec("mining"), "t");
        Files.createDirectories(tmp.resolve("backups"));
        // a file where the temporary backup should go makes writing it fail
        String stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                .format(java.time.LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(clock.get()), java.time.ZoneId.systemDefault()));
        Files.createDirectories(tmp.resolve("backups").resolve("mining-" + stamp + ".zip.part").resolve("block"));
        Result r = await(mgr.delete("mining"));
        assertFalse(r.ok());
        assertEquals("backup-failed", r.key());
        assertTrue(Files.isDirectory(access.folder("mining")), "files are still there");
        assertTrue(mgr.managed("mining").isPresent());
        assertTrue(store.find(mgr.settings().serverId(), "mining").isPresent());
        assertNotNull(server.getWorld("mining"), "the world is loaded again");
        assertEquals(0, mgr.busyCount());
    }

    @Test
    void deleteOfAnUnloadedWorldWorksToo() throws Exception {
        mgr.create(spec("mining"), "t");
        await(mgr.unload("mining"));
        assertTrue(await(mgr.delete("mining")).ok());
        assertFalse(Files.exists(access.folder("mining")));
    }

    @Test
    void regenerateBacksUpAndStartsFromTheNewSeedKeepingSettings() throws Exception {
        mgr.create(spec("mining"), "t");
        mgr.setPvp("mining", false);
        Files.writeString(access.folder("mining").resolve("region").resolve("built.txt"), "my castle");
        Result r = await(mgr.regenerate("mining", 99L));
        assertTrue(r.ok(), r.toString());
        assertEquals("regenerated", r.key());
        ManagedWorld m = mgr.managed("mining").orElseThrow();
        assertEquals(99L, m.spec().seed());
        assertFalse(m.pvp());
        assertEquals(WorldKind.FLAT, m.spec().kind());
        assertFalse(Files.exists(access.folder("mining").resolve("region").resolve("built.txt")), "the old world is gone");
        assertEquals(99L, store.find(mgr.settings().serverId(), "mining").orElseThrow().spec().seed());
        try (var z = new java.util.zip.ZipFile(tmp.resolve("backups").resolve(r.detail()).toFile())) {
            assertNotNull(z.getEntry("region/built.txt"), "the castle is in the backup");
        }
        assertNotNull(server.getWorld("mining"));
    }

    @Test
    void regenerateKeepsAnUnloadedWorldUnloaded() throws Exception {
        mgr.create(spec("mining"), "t");
        await(mgr.unload("mining"));
        assertTrue(await(mgr.regenerate("mining", null)).ok());
        assertNull(server.getWorld("mining"));
        assertTrue(Files.isDirectory(access.folder("mining")));
    }

    @Test
    void onlyTheNewestBackupsAreKept() throws Exception {
        for (int i = 0; i < 4; i++) {
            if (mgr.managed("mining").isEmpty()) {
                mgr.create(spec("mining"), "t");
            }
            clock.addAndGet(5_000);
            assertTrue(await(mgr.regenerate("mining", (long) i)).ok());
        }
        assertEquals(2, mgr.backups("mining").size(), "keep-per-world is 2");
    }

    @Test
    void teleportGoesToTheSpawnOfAnyLoadedWorld() throws Exception {
        mgr.create(spec("mining"), "t");
        PlayerMock p = server.addPlayer("Anna");
        assertEquals(dev.nexus.core.teleport.TeleportResult.SUCCESS, await(mgr.teleport(p, "mining")));
        assertEquals("mining", p.getWorld().getName());
        await(mgr.unload("mining"));
        assertEquals(dev.nexus.core.teleport.TeleportResult.FAILED, await(mgr.teleport(p, "mining")));
    }

    @Test
    void setSpawnNeedsYouToStandInTheWorld() throws Exception {
        mgr.create(spec("mining"), "t");
        PlayerMock p = server.addPlayer("Anna");
        assertEquals("not-in-world", mgr.setSpawn("mining", p.getLocation()).key());
        p.teleport(new org.bukkit.Location(server.getWorld("mining"), 40, 70, -12));
        assertTrue(mgr.setSpawn("mining", p.getLocation()).ok());
        assertEquals(40, server.getWorld("mining").getSpawnLocation().getBlockX());
        assertEquals("not-managed", mgr.setSpawn("world", server.getWorld("world").getSpawnLocation()).key());
    }

    @Test
    void autoloadWorldsLoadOneByOneAndOthersStayOff() throws Exception {
        mgr.create(spec("one1"), "t");
        mgr.create(spec("two2"), "t");
        mgr.setAutoload("two2", false);
        await(mgr.unload("one1"));
        await(mgr.unload("two2"));
        WorldManager fresh = manager(mgr.settings());
        java.util.List<Long> delays = new java.util.ArrayList<>();
        fresh.loadAutoloadWorlds((task, delay) -> {
            delays.add(delay);
            task.run();
        });
        assertEquals(1, delays.size());
        assertNotNull(server.getWorld("one1"));
        assertNull(server.getWorld("two2"));
    }

    @Test
    void listShowsManagedWorldsFirstAndMarksTheRest() throws Exception {
        mgr.create(spec("mining"), "t");
        var views = mgr.views();
        assertEquals("mining", views.getFirst().name());
        assertTrue(views.getFirst().managed());
        var vanilla = mgr.view("world").orElseThrow();
        assertFalse(vanilla.managed());
        assertTrue(vanilla.loaded());
    }
}
