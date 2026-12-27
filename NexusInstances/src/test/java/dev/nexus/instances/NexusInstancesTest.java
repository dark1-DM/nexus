package dev.nexus.instances;

import dev.nexus.core.NexusCore;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(60)
class NexusInstancesTest {

    private ServerMock server;
    private NexusCore core;
    private NexusInstances plugin;
    private InstanceStore store;
    private AtomicLong clock;
    @TempDir
    Path tmp;
    private Path container;
    private Path templatesDir;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusInstances.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        store = new InstanceStore(core.database());
        clock = new AtomicLong(1_000_000);
        container = Files.createDirectories(tmp.resolve("worlds"));
        templatesDir = Files.createDirectories(tmp.resolve("templates"));
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    // ------------------------------------------------------------------ helpers

    private InstanceSettings settings(int max, int queue, double quotaMb) {
        return new InstanceSettings("test", "nxi_", max, queue, 1, 2, (long) (quotaMb * 1024 * 1024), 120, 120, true, "", 60);
    }

    private InstanceTemplate template(String name, String source, int pool, int ttl, int idle) {
        YamlConfiguration y = new YamlConfiguration();
        y.set("generator", source.isEmpty() ? "void" : "template");
        y.set("source", source);
        y.set("pool-size", pool);
        y.set("ttl-minutes", ttl);
        y.set("idle-seconds", idle);
        y.set("max-players", 2);
        y.set("pvp", false);
        y.set("mobs", false);
        y.set("spawn.x", 3.5);
        y.set("spawn.y", 70);
        y.set("spawn.z", 4.5);
        y.set("gamerules.keepInventory", true);
        y.set("gamerules.notARealRule", true);
        return InstanceTemplate.from(name, y, InstanceSettings.from(plugin.settingsFile(), "x"));
    }

    private InstanceManager manager(InstanceSettings s, InstanceTemplate... ts) {
        Map<String, InstanceTemplate> map = new LinkedHashMap<>();
        for (InstanceTemplate t : ts) {
            map.put(t.name(), t);
        }
        return new InstanceManager(plugin, store, s, new BukkitWorlds(), container, templatesDir, () -> map, clock::get);
    }

    /** Runs the loader until nothing more is ready; copies are on background threads, so wait for them. */
    private void settle(InstanceManager m, int expectedLoads) throws Exception {
        int loaded = 0;
        long end = System.currentTimeMillis() + 10_000;
        while (loaded < expectedLoads && System.currentTimeMillis() < end) {
            if (m.processReady()) {
                loaded++;
            } else {
                Thread.sleep(10);
            }
        }
        assertEquals(expectedLoads, loaded, "worlds loaded");
    }

    private Instance make(InstanceManager m, String template) throws Exception {
        CompletableFuture<CreateResult> f = m.create(template, null, List.of());
        settle(m, 1);
        CreateResult r = f.get();
        assertTrue(r.ok(), r.status() + " " + r.detail());
        return r.instance();
    }

    private PlayerMock player(String name) {
        PlayerMock p = server.addPlayer(name);
        p.setLocation(new Location(server.getWorld("world"), 10, 64, 10));
        return p;
    }

    private long instanceFolders() throws IOException {
        try (var s = Files.list(container)) {
            return s.filter(Files::isDirectory).count();
        }
    }

    // ------------------------------------------------------------------ creating

    @Test
    void anInstanceIsOnlyLoadedWhenTheBudgetAllowsAndGetsItsRules() throws Exception {
        InstanceManager m = manager(settings(5, 5, 100), template("void", "", 0, 60, 60));
        CompletableFuture<CreateResult> f = m.create("void", null, List.of());
        assertFalse(f.isDone(), "the world is not loaded on the calling tick");
        assertEquals(0, m.loadedWorlds());
        settle(m, 1);
        Instance i = f.get().instance();
        assertEquals(Instance.State.ACTIVE, i.state());
        assertNotNull(server.getWorld(i.worldName()));
        assertFalse(i.world().getPVP());
        assertEquals(3, i.world().getSpawnLocation().getBlockX());
        assertEquals(1, m.loadedWorlds());
    }

    @Test
    void oneWorldIsLoadedPerCallEvenWhenManyAreReady() throws Exception {
        InstanceManager m = manager(settings(10, 5, 100), template("void", "", 0, 60, 60));
        List<CompletableFuture<CreateResult>> fs = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            fs.add(m.create("void", null, List.of()));
        }
        long end = System.currentTimeMillis() + 5000;
        while (m.all().stream().anyMatch(i -> i.state() == Instance.State.PREPARING) && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
        assertEquals(0, m.loadedWorlds(), "nothing loads until the budgeted call");
        assertTrue(m.processReady());
        assertEquals(1, m.loadedWorlds());
        assertTrue(m.processReady());
        assertEquals(2, m.loadedWorlds());
        assertEquals(2, fs.stream().filter(CompletableFuture::isDone).count());
    }

    @Test
    void unknownTemplateIsRefused() throws Exception {
        InstanceManager m = manager(settings(5, 5, 100), template("void", "", 0, 60, 60));
        assertEquals(CreateResult.Status.UNKNOWN_TEMPLATE, m.create("nope", null, List.of()).get().status());
    }

    @Test
    void aTemplateFolderIsCopiedWithoutItsPerWorldFiles() throws Exception {
        Path src = Files.createDirectories(templatesDir.resolve("dungeon/region"));
        Files.writeString(src.resolve("r.0.0.mca"), "chunks");
        Files.writeString(templatesDir.resolve("dungeon/level.dat"), "level");
        Files.writeString(templatesDir.resolve("dungeon/uid.dat"), "uid");
        Files.writeString(templatesDir.resolve("dungeon/session.lock"), "lock");
        InstanceManager m = manager(settings(5, 5, 100), template("dungeon", "dungeon", 0, 60, 60));
        Instance i = make(m, "dungeon");
        Path copy = container.resolve(i.worldName());
        assertEquals("chunks", Files.readString(copy.resolve("region/r.0.0.mca")));
        assertTrue(Files.exists(copy.resolve("level.dat")));
        assertFalse(Files.exists(copy.resolve("uid.dat")), "uid.dat must be new for every world");
        assertFalse(Files.exists(copy.resolve("session.lock")));
        assertTrue(Files.exists(templatesDir.resolve("dungeon/level.dat")), "the template itself is untouched");
    }

    @Test
    void aMissingTemplateFolderFailsCleanlyWithoutLeaks() throws Exception {
        InstanceManager m = manager(settings(5, 5, 100), template("ghost", "nothere", 0, 60, 60));
        CreateResult r = m.create("ghost", null, List.of()).get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(CreateResult.Status.FAILED, r.status());
        assertEquals(0, m.all().size());
        assertEquals(0, m.reservedBytes());
        assertEquals(0, instanceFolders());
    }

    @Test
    void theDiskQuotaStopsNewInstances() throws Exception {
        Files.createDirectories(templatesDir.resolve("big"));
        Files.write(templatesDir.resolve("big/level.dat"), new byte[600 * 1024]);
        InstanceManager m = manager(settings(10, 5, 1), template("big", "big", 0, 60, 60));
        Instance first = make(m, "big");
        assertEquals(CreateResult.Status.DISK_FULL, m.create("big", null, List.of()).get().status());
        m.close(first, "manual");
        assertEquals(0, m.reservedBytes(), "space is given back");
        assertTrue(m.create("big", null, List.of()) != null);
    }

    // ------------------------------------------------------------------ capacity, queue, pool

    @Test
    void whenFullRequestsWaitAndTheNextIsRefusedThenAFreedSlotServesTheQueue() throws Exception {
        InstanceManager m = manager(settings(2, 1, 100), template("void", "", 0, 60, 60));
        Instance a = make(m, "void");
        Instance b = make(m, "void");
        CompletableFuture<CreateResult> waiting = m.create("void", null, List.of());
        assertFalse(waiting.isDone());
        assertEquals(1, m.queued());
        assertEquals(CreateResult.Status.QUEUE_FULL, m.create("void", null, List.of()).get().status());
        m.close(a, "manual");
        assertEquals(0, m.queued(), "the freed slot went to the queue");
        settle(m, 1);
        assertTrue(waiting.get().ok());
        assertEquals(2, m.used());
        assertNotNull(b);
    }

    @Test
    void aWaitingRequestTimesOut() throws Exception {
        InstanceManager m = manager(settings(1, 2, 100), template("void", "", 0, 0, 0));
        make(m, "void");
        CompletableFuture<CreateResult> waiting = m.create("void", null, List.of());
        clock.addAndGet(61_000);
        m.maintain();
        assertEquals(CreateResult.Status.TIMED_OUT, waiting.get().status());
        assertEquals(0, m.queued());
    }

    @Test
    void sparesAreKeptReadyAndClaimedInstantly() throws Exception {
        InstanceManager m = manager(settings(5, 5, 100), template("void", "", 2, 60, 60));
        m.maintain();
        settle(m, 2);
        assertEquals(2, m.pooledCount("void"));
        assertEquals(0, m.used(), "spares do not use a slot");
        UUID owner = UUID.randomUUID();
        CompletableFuture<CreateResult> f = m.create("void", owner, List.of(owner));
        assertTrue(f.isDone(), "a spare is handed out at once");
        assertEquals(Instance.State.ACTIVE, f.get().instance().state());
        assertEquals(owner, f.get().instance().owner());
        assertEquals(1, m.used());
        m.maintain();
        settle(m, 1);
        assertEquals(2, m.pooledCount("void"), "the pool is refilled");
    }

    // ------------------------------------------------------------------ enter, leave, return

    @Test
    void enteringSavesWhereYouWereAndLeavingSendsYouBack() throws Exception {
        InstanceManager m = manager(settings(5, 5, 100), template("void", "", 0, 60, 60));
        Instance i = make(m, "void");
        PlayerMock p = player("Anna");
        Location before = p.getLocation().clone();
        assertEquals(InstanceManager.EnterResult.OK, m.enter(p, i));
        assertEquals(i.world(), p.getWorld());
        assertEquals(3.5, p.getLocation().getX(), 0.01);
        assertEquals(1, i.players());
        m.leave(p);
        assertEquals("world", p.getWorld().getName());
        assertEquals(before.getX(), p.getLocation().getX(), 0.01);
        assertEquals(0, i.players());
    }

    @Test
    void enteringChecksTheInviteListAndTheCapacity() throws Exception {
        InstanceManager m = manager(settings(5, 5, 100), template("void", "", 0, 60, 60));
        PlayerMock owner = player("Owner");
        PlayerMock friend = player("Friend");
        PlayerMock stranger = player("Stranger");
        PlayerMock extra = player("Extra");
        CompletableFuture<CreateResult> f = m.create("void", owner.getUniqueId(), List.of(owner.getUniqueId(), friend.getUniqueId()));
        settle(m, 1);
        Instance i = f.get().instance();
        assertEquals(InstanceManager.EnterResult.NOT_ALLOWED, m.enter(stranger, i));
        assertEquals(InstanceManager.EnterResult.OK, m.enter(owner, i));
        assertEquals(InstanceManager.EnterResult.OK, m.enter(friend, i));
        i.allowed().add(extra.getUniqueId());
        assertEquals(InstanceManager.EnterResult.FULL, m.enter(extra, i), "max-players is 2");
    }

    @Test
    void closingMovesEveryoneOutAndRemovesTheWorldAndFolder() throws Exception {
        InstanceManager m = manager(settings(5, 5, 100), template("void", "", 0, 60, 60));
        Instance i = make(m, "void");
        PlayerMock p = player("Anna");
        m.enter(p, i);
        String name = i.worldName();
        List<String> events = new ArrayList<>();
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler
            public void on(InstanceClosedEvent e) {
                events.add(e.reason() + ":" + e.instance().id());
            }
        }, plugin);
        assertTrue(m.close(i, "manual"));
        assertEquals("world", p.getWorld().getName());
        assertNull(server.getWorld(name));
        assertEquals(Instance.State.CLOSED, i.state());
        assertEquals(List.of("manual:" + i.id()), events);
        assertTrue(m.get(i.id()).isEmpty());
        long end = System.currentTimeMillis() + 3000;
        while (Files.exists(container.resolve(name)) && System.currentTimeMillis() < end) {
            Thread.sleep(10);
        }
        assertFalse(Files.exists(container.resolve(name)));
    }

    @Test
    void aPlayerWhoWasInsideWhenTheServerStoppedIsSentBackOnJoin() throws Exception {
        InstanceManager m = manager(settings(5, 5, 100), template("void", "", 0, 60, 60));
        Instance i = make(m, "void");
        PlayerMock p = player("Anna");
        UUID id = p.getUniqueId();
        m.enter(p, i);
        // the return place is written in the background; wait for it
        long end = System.currentTimeMillis() + 3000;
        while (store.returnOf(id).isEmpty() && System.currentTimeMillis() < end) {
            server.getScheduler().performTicks(1);
            Thread.sleep(10);
        }
        assertTrue(store.returnOf(id).isPresent());
        p.disconnect();
        m.closeNow(i, "shutdown"); // simulates the world being gone at the next start
        assertEquals(0, m.trackedPlayers(), "nothing is kept in memory for a player who never comes back");
        PlayerMock back = new PlayerMock(server, "Anna", id);
        server.addPlayer(back);
        back.setLocation(new Location(server.getWorld("world"), 0, 64, 0));
        assertTrue(m.recoverPlayer(back));
        assertEquals(10, back.getLocation().getX(), 0.01, "back at the saved place");
        assertTrue(store.returnOf(id).isEmpty());
    }

    // ------------------------------------------------------------------ lifetime

    @Test
    void emptyInstancesCloseAfterTheIdleTimeButOccupiedOnesStay() throws Exception {
        InstanceManager m = manager(settings(5, 5, 100), template("void", "", 0, 0, 60));
        Instance idle = make(m, "void");
        Instance busy = make(m, "void");
        PlayerMock p = player("Anna");
        m.enter(p, busy);
        clock.addAndGet(61_000);
        m.maintain();
        assertEquals(Instance.State.CLOSED, idle.state());
        assertEquals(Instance.State.ACTIVE, busy.state());
        clock.addAndGet(600_000);
        m.maintain();
        assertEquals(Instance.State.ACTIVE, busy.state(), "someone is inside");
    }

    @Test
    void theLifetimeLimitClosesEvenAnOccupiedInstance() throws Exception {
        InstanceManager m = manager(settings(5, 5, 100), template("void", "", 0, 10, 0));
        Instance i = make(m, "void");
        PlayerMock p = player("Anna");
        m.enter(p, i);
        clock.addAndGet(9 * 60_000);
        m.maintain();
        assertEquals(Instance.State.ACTIVE, i.state());
        clock.addAndGet(2 * 60_000);
        m.maintain();
        assertEquals(Instance.State.CLOSED, i.state());
        assertEquals("world", p.getWorld().getName());
    }

    // ------------------------------------------------------------------ safety and recovery

    @Test
    void orphanWorldsFromACrashAreRemovedButOtherFoldersAreNot() throws Exception {
        Files.createDirectories(container.resolve("nxi_abcd1234/region"));
        Files.writeString(container.resolve("nxi_abcd1234/level.dat"), "x");
        Files.createDirectories(container.resolve("world_nether"));
        Files.createDirectories(container.resolve("nxi_has space"));
        Files.createDirectories(container.resolve("nxi_UPPER"));
        InstanceManager m = manager(settings(5, 5, 100), template("void", "", 0, 60, 60));
        assertEquals(1, m.recoverOrphans());
        assertFalse(Files.exists(container.resolve("nxi_abcd1234")));
        assertTrue(Files.exists(container.resolve("world_nether")));
        assertTrue(Files.exists(container.resolve("nxi_has space")), "not a name this plugin makes");
        assertTrue(Files.exists(container.resolve("nxi_UPPER")));
    }

    @Test
    void rowsLeftOpenByACrashAreMarkedClosed() throws Exception {
        InstanceManager m = manager(settings(5, 5, 100), template("void", "", 0, 60, 60));
        Instance i = make(m, "void");
        long end = System.currentTimeMillis() + 3000;
        while (store.openOnServer("test").isEmpty() && System.currentTimeMillis() < end) {
            server.getScheduler().performTicks(1);
            Thread.sleep(10);
        }
        assertEquals(List.of(i.id()), store.openOnServer("test"));
        InstanceManager after = manager(settings(5, 5, 100), template("void", "", 0, 60, 60));
        after.recoverOrphans();
        assertTrue(store.openOnServer("test").isEmpty());
    }

    @Test
    void deletingNeverEscapesTheWorldFolder() throws Exception {
        Path outside = Files.createDirectories(tmp.resolve("outside"));
        Files.writeString(outside.resolve("keep.txt"), "x");
        assertFalse(DiskUtil.deleteInstanceFolder(container, "nxi_", "../outside"));
        assertFalse(DiskUtil.deleteInstanceFolder(container, "nxi_", "nxi_../outside"));
        assertFalse(DiskUtil.deleteInstanceFolder(container, "nxi_", "world"));
        assertFalse(DiskUtil.deleteInstanceFolder(container, "nxi_", null));
        Files.createSymbolicLink(container.resolve("nxi_linked12"), outside);
        assertFalse(DiskUtil.deleteInstanceFolder(container, "nxi_", "nxi_linked12"), "a link is never followed");
        assertTrue(Files.exists(outside.resolve("keep.txt")));
    }

    @Test
    void templateNamesCannotPointOutsideTheTemplatesFolder() throws Exception {
        Files.writeString(tmp.resolve("secret.txt"), "s");
        InstanceManager m = manager(settings(5, 5, 100), template("evil", "../worlds", 0, 60, 60));
        CreateResult r = m.create("evil", null, List.of()).get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertEquals(CreateResult.Status.FAILED, r.status());
    }

    @Test
    void shutdownClosesEverythingAndAnswersWaiters() throws Exception {
        InstanceManager m = manager(settings(1, 2, 100), template("void", "", 0, 60, 60));
        Instance i = make(m, "void");
        CompletableFuture<CreateResult> waiting = m.create("void", null, List.of());
        PlayerMock p = player("Anna");
        m.enter(p, i);
        m.shutdown();
        assertEquals(CreateResult.Status.SHUTTING_DOWN, waiting.get().status());
        assertEquals(0, m.loadedWorlds());
        assertEquals("world", p.getWorld().getName());
        assertEquals(0, instanceFolders());
        assertEquals(CreateResult.Status.SHUTTING_DOWN, m.create("void", null, List.of()).get().status());
    }

    @Test
    void manyCreateAndCloseCyclesLeaveNothingBehind() throws Exception {
        InstanceManager m = manager(settings(5, 5, 100), template("void", "", 0, 60, 60));
        int worldsBefore = server.getWorlds().size();
        for (int n = 0; n < 150; n++) {
            Instance i = make(m, "void");
            m.close(i, "manual");
        }
        assertEquals(worldsBefore, server.getWorlds().size(), "no world left loaded");
        assertEquals(0, m.loadedWorlds());
        assertEquals(0, m.all().size());
        assertEquals(0, m.reservedBytes());
        assertEquals(150, m.createdTotal());
        assertEquals(150, m.closedTotal());
        long end = System.currentTimeMillis() + 5000;
        while (instanceFolders() > 0 && System.currentTimeMillis() < end) {
            Thread.sleep(20);
        }
        assertEquals(0, instanceFolders(), "no folder left on disk");
    }

    // ------------------------------------------------------------------ commands and menu

    @Test
    void theCommandsCreateJoinLeaveAndCloseAnInstance() throws Exception {
        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        admin.setLocation(new Location(server.getWorld("world"), 10, 64, 10));
        admin.performCommand("instance create void");
        long end = System.currentTimeMillis() + 8000;
        while (plugin.manager().active().isEmpty() && System.currentTimeMillis() < end) {
            plugin.manager().processReady();
            Thread.sleep(10);
        }
        assertEquals(1, plugin.manager().active().size());
        server.getScheduler().performTicks(2);
        Instance i = plugin.manager().active().get(0);
        assertEquals(i.world(), admin.getWorld(), "the creator is taken in");
        admin.performCommand("instance leave");
        assertEquals("world", admin.getWorld().getName());
        admin.performCommand("instance join " + i.id());
        assertEquals(i.world(), admin.getWorld());
        admin.performCommand("instance close " + i.id());
        assertEquals(0, plugin.manager().active().size());
        assertEquals("world", admin.getWorld().getName());
    }

    @Test
    void permissionsAreEnforced() throws Exception {
        PlayerMock p = server.addPlayer("Plain");
        p.addAttachment(plugin, "nexusinstances.create", false);
        p.addAttachment(plugin, "nexusinstances.close", false);
        p.performCommand("instance create void");
        assertEquals(0, plugin.manager().used());
        assertTrue(plugin.manager().all().isEmpty());
    }

    @Test
    void theMenuListsInstancesWithoutRawPlaceholders() throws Exception {
        Instance i = make(plugin.manager(), "void");
        PlayerMock p = server.addPlayer("Anna");
        p.setOp(true);
        new dev.nexus.instances.menu.InstancesMenu(plugin).open(p);
        server.getScheduler().performTicks(2);
        var inv = p.getOpenInventory().getTopInventory();
        assertNotNull(inv);
        boolean found = false;
        for (var item : inv.getContents()) {
            if (item == null || item.getItemMeta() == null) {
                continue;
            }
            String text = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                    .serialize(item.getItemMeta().displayName() == null ? net.kyori.adventure.text.Component.empty() : item.getItemMeta().displayName());
            assertFalse(text.contains("<") && text.contains(">") && !text.startsWith("<"), text);
            if (text.contains(i.id())) {
                found = true;
            }
        }
        assertTrue(found, "the instance is in the menu");
    }
}
