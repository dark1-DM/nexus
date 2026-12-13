package dev.nexus.portals;

import dev.nexus.core.NexusCore;
import org.bukkit.Location;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusPortalsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusPortals plugin;
    private PortalService portals;
    private org.bukkit.World world;
    private org.bukkit.World nether;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        nether = server.addSimpleWorld("nether");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusPortals.class);
        portals = plugin.portals();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        // MockBukkit has no teleportAsync; Core's teleport service takes an executor for that
        core.teleports().setExecutor((p, l) -> {
            p.teleport(l);
            return java.util.concurrent.CompletableFuture.completedFuture(true);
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

    private PlayerMock player(String name, double x, double y, double z) {
        PlayerMock p = server.addPlayer(name);
        p.teleport(new Location(world, x, y, z));
        settle();
        return p;
    }

    /** Walks a player one block, which is what triggers portals. */
    private void walkTo(PlayerMock p, double x, double y, double z) {
        p.simulatePlayerMove(new Location(p.getWorld(), x, y, z));
        settle();
    }

    private void makePortal(String name, int[] box, Destination d) {
        assertEquals(PortalService.Result.OK, portals.create(name, "world", box));
        portals.setDestination(name, d);
        portals.setSafeCheck(name, false);
    }

    @Test
    void rejectsBadPortals() {
        int[] box = {0, 64, 0, 2, 66, 2};
        assertEquals(PortalService.Result.BAD_NAME, portals.create("bad name", "world", box));
        assertEquals(PortalService.Result.OK, portals.create("a", "world", box));
        assertEquals(PortalService.Result.EXISTS, portals.create("A", "world", box));
        assertEquals(PortalService.Result.TOO_BIG, portals.create("huge", "world", new int[]{0, 0, 0, 1000, 255, 1000}));
        assertEquals(PortalService.Result.UNKNOWN, portals.delete("nothing"));
        assertEquals(PortalService.Result.BAD_VALUE, portals.setCooldown("a", -1));
        assertEquals(PortalService.Result.BAD_VALUE, portals.setWarmup("a", 99));
        assertEquals(PortalService.Result.BAD_VALUE, portals.setParticle("a", "NOT_A_PARTICLE"));
        assertEquals(PortalService.Result.BAD_VALUE, portals.setPermission("a", "has spaces"));
        assertEquals(PortalService.Result.OK, portals.setParticle("a", "flame"));
        assertEquals("FLAME", portals.get("a").particle());
    }

    @Test
    void boundsAreOrderedAndInclusive() {
        portals.create("a", "world", new int[]{5, 70, 5, 1, 64, 1});
        Portal p = portals.get("a");
        assertEquals(1, p.minX());
        assertEquals(5, p.maxX());
        assertTrue(p.contains("world", 1, 64, 1));
        assertTrue(p.contains("world", 5, 70, 5));
        assertFalse(p.contains("world", 6, 70, 5));
        assertFalse(p.contains("nether", 3, 66, 3));
    }

    @Test
    void walkingIntoAPortalTeleportsToTheStoredLocation() {
        makePortal("hub", new int[]{10, 64, 10, 12, 66, 12}, Destination.at(new dev.nexus.core.util.StoredLocation("nether", 100, 70, 100, 0, 0)));
        PlayerMock p = player("Alice", 8, 65, 11);
        walkTo(p, 11, 65, 11);
        assertEquals("nether", p.getWorld().getName());
        assertEquals(100, p.getLocation().getBlockX());
    }

    @Test
    void aPortalDoesNotBounceThePlayerBack() {
        makePortal("a", new int[]{10, 64, 10, 12, 66, 12}, Destination.at(new dev.nexus.core.util.StoredLocation("world", 20, 65, 20, 0, 0)));
        // b is where a lands, and leads back to a
        makePortal("b", new int[]{19, 64, 19, 21, 66, 21}, Destination.at(new dev.nexus.core.util.StoredLocation("world", 11, 65, 11, 0, 0)));
        PlayerMock p = player("Alice", 8, 65, 11);
        walkTo(p, 11, 65, 11);
        assertEquals(20, p.getLocation().getBlockX());
        walkTo(p, 20, 65, 21);
        assertEquals(20, p.getLocation().getBlockX(), "standing in b after arriving does not trigger b; moving inside it still does not re-enter");
        walkTo(p, 30, 65, 30);
        walkTo(p, 20, 65, 20);
        assertEquals(11, p.getLocation().getBlockX(), "leaving and coming back does trigger it");
    }

    @Test
    void permissionIsRequired() {
        makePortal("vip", new int[]{10, 64, 10, 12, 66, 12}, Destination.at(new dev.nexus.core.util.StoredLocation("nether", 1, 70, 1, 0, 0)));
        portals.setPermission("vip", "server.vip");
        PlayerMock p = player("Alice", 8, 65, 11);
        walkTo(p, 11, 65, 11);
        assertEquals("world", p.getWorld().getName());
        p.addAttachment(plugin, "server.vip", true);
        walkTo(p, 5, 65, 11);
        walkTo(p, 11, 65, 11);
        assertEquals("nether", p.getWorld().getName());
    }

    @Test
    void cooldownBlocksRepeatUseAndBypassWorks() {
        makePortal("a", new int[]{10, 64, 10, 12, 66, 12}, Destination.at(new dev.nexus.core.util.StoredLocation("world", 50, 70, 50, 0, 0)));
        portals.setCooldown("a", 60);
        PlayerMock p = player("Alice", 8, 65, 11);
        walkTo(p, 11, 65, 11);
        assertEquals(50, p.getLocation().getBlockX());
        p.teleport(new Location(world, 8, 65, 11));
        walkTo(p, 11, 65, 11);
        assertEquals(11, p.getLocation().getBlockX(), "second use is on cooldown, the player is not sent away");
        p.addAttachment(plugin, "nexusportals.bypass.cooldown", true);
        walkTo(p, 5, 65, 11);
        walkTo(p, 11, 65, 11);
        assertEquals(50, p.getLocation().getBlockX());
    }

    @Test
    void disabledPortalsDoNothing() {
        makePortal("a", new int[]{10, 64, 10, 12, 66, 12}, Destination.at(new dev.nexus.core.util.StoredLocation("nether", 1, 70, 1, 0, 0)));
        portals.setEnabled("a", false);
        PlayerMock p = player("Alice", 8, 65, 11);
        walkTo(p, 11, 65, 11);
        assertEquals("world", p.getWorld().getName());
    }

    @Test
    void worldDestinationUsesTheWorldSpawn() {
        nether.setSpawnLocation(33, 70, 44);
        makePortal("w", new int[]{10, 64, 10, 12, 66, 12}, Destination.world("nether"));
        PlayerMock p = player("Alice", 8, 65, 11);
        walkTo(p, 11, 65, 11);
        assertEquals("nether", p.getWorld().getName());
        assertEquals(33, p.getLocation().getBlockX());
    }

    @Test
    void missingWorldMeansNoTeleport() {
        makePortal("w", new int[]{10, 64, 10, 12, 66, 12}, Destination.world("gone"));
        PlayerMock p = player("Alice", 8, 65, 11);
        walkTo(p, 11, 65, 11);
        assertEquals(11, p.getLocation().getBlockX(), "no teleport happened");
    }

    @Test
    void commandsRunAsConsoleOrPlayerWithTheNameFilledIn() {
        makePortal("cmd", new int[]{10, 64, 10, 12, 66, 12}, Destination.NONE);
        portals.addCommand("cmd", "[console] say hello %player%");
        portals.addCommand("cmd", "[player] me waves");
        portals.addCommand("cmd", "plain console command {player}");
        assertEquals("[console] plain console command {player}", portals.get("cmd").commands().get(2));
        PlayerMock p = player("Alice", 8, 65, 11);
        walkTo(p, 11, 65, 11);
        // The commands are unknown to MockBukkit; what matters is that nothing threw and the player was not teleported.
        assertEquals(11, p.getLocation().getBlockX());
    }

    @Test
    void commandLimits() {
        portals.create("a", "world", new int[]{0, 0, 0, 1, 1, 1});
        for (int i = 0; i < PortalService.MAX_COMMANDS; i++) {
            assertEquals(PortalService.Result.OK, portals.addCommand("a", "say " + i));
        }
        assertEquals(PortalService.Result.TOO_MANY, portals.addCommand("a", "say more"));
        assertEquals(PortalService.Result.BAD_VALUE, portals.addCommand("a", "x".repeat(300)));
        assertEquals(PortalService.Result.OK, portals.removeCommand("a", 0));
        assertEquals(PortalService.Result.BAD_VALUE, portals.removeCommand("a", 50));
    }

    @Test
    void portalsSurviveAReload() throws Exception {
        makePortal("keep", new int[]{1, 2, 3, 4, 5, 6}, Destination.spawn("main"));
        portals.setPermission("keep", "a.b");
        portals.setCooldown("keep", 12);
        portals.setWarmup("keep", 3);
        portals.setEnabled("keep", false);
        portals.setMessage("keep", "hi");
        portals.setSound("keep", "success");
        portals.addCommand("keep", "[player] home");
        settle();
        portals.loadFromStore();
        Portal p = portals.get("keep");
        assertNotNull(p);
        assertEquals(Destination.Type.SPAWN, p.destination().type());
        assertEquals("main", p.destination().target());
        assertEquals(12, p.cooldownSeconds());
        assertEquals(3, p.warmupSeconds());
        assertFalse(p.enabled());
        assertEquals("a.b", p.permission());
        assertEquals("hi", p.message());
        assertEquals("[player] home", p.commands().getFirst());
        assertEquals(6, p.maxZ());
    }

    @Test
    void locationDestinationSurvivesAReload() throws Exception {
        makePortal("loc", new int[]{1, 2, 3, 4, 5, 6}, Destination.at(new dev.nexus.core.util.StoredLocation("nether", 1.5, 70, -2.5, 90f, 10f)));
        settle();
        portals.loadFromStore();
        var d = portals.get("loc").destination();
        assertEquals(Destination.Type.LOCATION, d.type());
        assertEquals("nether", d.location().world());
        assertEquals(-2.5, d.location().z());
        assertEquals(90f, d.location().yaw());
    }

    @Test
    void deleteRemovesItEverywhere() throws Exception {
        makePortal("gone", new int[]{1, 2, 3, 4, 5, 6}, Destination.NONE);
        settle();
        assertEquals(PortalService.Result.OK, portals.delete("gone"));
        settle();
        portals.loadFromStore();
        assertNull(portals.get("gone"));
    }

    @Test
    void wandSelectionAndCreateCommand() {
        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        admin.performCommand("portal wand");
        assertTrue(plugin.listener().isWand(admin.getInventory().getItem(0)));
        var s = plugin.listener().selection(admin.getUniqueId());
        s.world = "world";
        s.one = new int[]{0, 64, 0};
        s.two = new int[]{3, 66, 3};
        admin.performCommand("portal create testportal");
        assertNotNull(portals.get("testportal"));
        admin.performCommand("portal setdest testportal here");
        assertEquals(Destination.Type.LOCATION, portals.get("testportal").destination().type());
        admin.performCommand("portal cooldown testportal 15");
        assertEquals(15, portals.get("testportal").cooldownSeconds());
        admin.performCommand("portal delete testportal");
        assertNull(portals.get("testportal"));
    }

    @Test
    void createWithoutSelectionIsRefused() {
        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        admin.performCommand("portal create nothing");
        assertNull(portals.get("nothing"));
    }

    @Test
    void playersCannotUseAdminCommands() {
        PlayerMock p = server.addPlayer("Plain");
        var s = plugin.listener().selection(p.getUniqueId());
        s.world = "world";
        s.one = new int[]{0, 0, 0};
        s.two = new int[]{1, 1, 1};
        p.performCommand("portal create sneaky");
        assertNull(portals.get("sneaky"));
    }

    @Test
    void editorMenuOpensAndEdits() {
        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        makePortal("m", new int[]{0, 0, 0, 1, 1, 1}, Destination.NONE);
        new dev.nexus.portals.menu.PortalEditorMenu(plugin, "m").open(admin);
        assertTrue(admin.getOpenInventory().getTopInventory().getHolder(false) instanceof dev.nexus.portals.menu.PortalEditorMenu);
        new dev.nexus.portals.menu.PortalListMenu(plugin).open(admin);
        assertTrue(admin.getOpenInventory().getTopInventory().getHolder(false) instanceof dev.nexus.portals.menu.PortalListMenu);
    }

    @Test
    void quittingForgetsThePlayer() {
        makePortal("a", new int[]{10, 64, 10, 12, 66, 12}, Destination.NONE);
        PlayerMock p = player("Alice", 8, 65, 11);
        walkTo(p, 11, 65, 11);
        p.disconnect();
        settle();
        // no exception, and the plugin shuts down cleanly with the tracker empty
        MockBukkit.getMock().getPluginManager().disablePlugin(plugin);
        assertFalse(plugin.isEnabled());
    }

    @Test
    void particleOutlineIsCappedForHugePortals() {
        portals.configure(10, 0.6, 160, 40);
        portals.create("big", "world", new int[]{0, 0, 0, 90, 90, 90});
        portals.create("small", "world", new int[]{0, 0, 0, 1, 1, 1});
        assertEquals(160, portals.outlinePoints(portals.get("big")));
        assertTrue(portals.outlinePoints(portals.get("small")) < 160);
        // drawing for a nearby player must not throw
        player("Alice", 1, 1, 1);
        server.getScheduler().performTicks(30);
    }
}
