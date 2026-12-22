package dev.nexus.worlds;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.worlds.menu.CreateMenu;
import dev.nexus.worlds.menu.WorldMenu;
import dev.nexus.worlds.menu.WorldsMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Difficulty;
import org.bukkit.World;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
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

import static org.junit.jupiter.api.Assertions.*;

/** The plugin as a player or admin meets it: commands, permissions, confirmations and menus. */
@Timeout(60)
class NexusWorldsPluginTest {

    private ServerMock server;
    private NexusCore core;
    private NexusWorlds plugin;
    private FakeWorlds access;
    @TempDir
    Path tmp;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusWorlds.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        core.teleports().setExecutor((p, loc) -> CompletableFuture.completedFuture(p.teleport(loc)));
        access = new FakeWorlds(Files.createDirectories(tmp.resolve("levels")));
        WorldSettings s = new WorldSettings("test", 20, java.util.List.of("nxi_"), Difficulty.NORMAL, true, true, true, 20, false, 0, 5, 0L, 30, "");
        plugin.useManager(new WorldManager(plugin.getLogger(), new WorldStore(core.database()), access, core.teleports(), s, tmp.resolve("backups"),
                Runnable::run, Runnable::run, System::currentTimeMillis));
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private PlayerMock admin() {
        PlayerMock p = server.addPlayer("Admin");
        p.setOp(true);
        drain(p);
        return p;
    }

    private static String drain(PlayerMock p) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = p.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private static Inventory top(PlayerMock p) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        return inv != null ? inv : org.bukkit.Bukkit.createInventory(null, 9);
    }

    private static InventoryHolder holder(PlayerMock p) {
        return top(p).getHolder();
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null
                ? "" : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private static int slotNamed(PlayerMock p, String text) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    private void click(PlayerMock p, String item) {
        int slot = slotNamed(p, item);
        assertTrue(slot >= 0, "no item called " + item + " in " + holder(p));
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, slot);
        server.getScheduler().performTicks(1);
    }

    @Test
    void theModuleIsRegisteredAndProvidesItsService() {
        assertNotNull(server.getServicesManager().load(WorldManager.class));
        assertNotNull(server.getCommandMap().getCommand("worlds"));
        assertTrue(core.capabilities().has("worlds"));
    }

    @Test
    void anAdminCreatesAWorldFromTheCommandLine() {
        PlayerMock a = admin();
        a.performCommand("worlds create arena type=flat env=nether seed=42 difficulty=hard structures=false");
        String out = drain(a);
        assertTrue(out.contains("arena"), out);
        World w = server.getWorld("arena");
        assertNotNull(w);
        assertEquals(Difficulty.HARD, w.getDifficulty());
        ManagedWorld m = plugin.manager().managed("arena").orElseThrow();
        assertEquals(WorldKind.FLAT, m.spec().kind());
        assertEquals(World.Environment.NETHER, m.spec().environment());
        assertEquals(42L, m.spec().seed());
        assertFalse(m.spec().structures());
    }

    @Test
    void aBadCreateIsExplainedAndNothingIsMade() {
        PlayerMock a = admin();
        a.performCommand("worlds create arena type=hilly");
        String bad = drain(a);
        assertTrue(bad.contains("hilly"), bad);
        a.performCommand("worlds create bad.name");
        a.performCommand("worlds create nxi_abcd");
        assertTrue(plugin.manager().managedWorlds().isEmpty());
    }

    @Test
    void playersWithoutPermissionCannotManageAnything() {
        PlayerMock a = admin();
        a.performCommand("worlds create arena");
        PlayerMock p = server.addPlayer("Plain");
        drain(p);
        for (String c : new String[]{"create other", "delete arena", "regenerate arena", "load arena", "unload arena", "difficulty arena peaceful",
                "pvp arena off", "autoload arena off", "tp arena", "backups arena", "setspawn", "reload"}) {
            p.performCommand("worlds " + c);
        }
        p.performCommand("worlds confirm arena");
        assertNull(server.getWorld("other"));
        assertNotNull(server.getWorld("arena"));
        assertEquals(Difficulty.NORMAL, plugin.manager().managed("arena").orElseThrow().spec().difficulty());
        assertEquals("world", p.getWorld().getName());
        p.performCommand("worlds list");
        p.performCommand("worlds info arena");
        String out = drain(p);
        assertTrue(out.contains("arena"), "list and info are open to everyone");
    }

    @Test
    void deleteAsksForConfirmationAndOnlyThenBacksUpAndRemoves() {
        PlayerMock a = admin();
        a.performCommand("worlds create arena");
        drain(a);
        a.performCommand("worlds delete arena");
        assertTrue(drain(a).contains("confirm"));
        assertNotNull(server.getWorld("arena"), "arming deletes nothing");
        assertTrue(Files.isDirectory(access.folder("arena")));
        a.performCommand("worlds confirm other");
        assertNotNull(server.getWorld("arena"));
        a.performCommand("worlds confirm arena");
        String out = drain(a);
        assertTrue(out.contains(".zip"), out);
        assertNull(server.getWorld("arena"));
        assertFalse(Files.exists(access.folder("arena")));
        assertEquals(1, plugin.manager().backups("arena").size());
        a.performCommand("worlds confirm arena");
        assertTrue(drain(a).contains("Nothing is waiting"), "a confirmation works once");
    }

    @Test
    void confirmationIsPersonalAndAdminOnly() {
        PlayerMock a = admin();
        a.performCommand("worlds create arena");
        a.performCommand("worlds delete arena");
        PlayerMock other = server.addPlayer("Other");
        other.setOp(true);
        other.performCommand("worlds confirm arena");
        assertNotNull(server.getWorld("arena"), "somebody else's confirmation does not count");
        a.performCommand("worlds confirm arena");
        assertNull(server.getWorld("arena"));
    }

    @Test
    void aPermissionTakenAwayBetweenArmingAndConfirmingStopsTheDelete() {
        PlayerMock a = admin();
        a.performCommand("worlds create arena");
        a.performCommand("worlds delete arena");
        a.setOp(false);
        a.performCommand("worlds confirm arena");
        assertNotNull(server.getWorld("arena"));
        assertTrue(Files.isDirectory(access.folder("arena")));
    }

    @Test
    void regenerateNeedsConfirmationAndKeepsABackup() throws Exception {
        PlayerMock a = admin();
        a.performCommand("worlds create arena seed=1");
        Files.writeString(access.folder("arena").resolve("region").resolve("castle.txt"), "built");
        a.performCommand("worlds regenerate arena 77");
        assertEquals(1L, plugin.manager().managed("arena").orElseThrow().spec().seed());
        a.performCommand("worlds confirm arena");
        assertEquals(77L, plugin.manager().managed("arena").orElseThrow().spec().seed());
        assertFalse(Files.exists(access.folder("arena").resolve("region").resolve("castle.txt")));
        assertEquals(1, plugin.manager().backups("arena").size());
    }

    @Test
    void serverWorldsCannotBeDeletedByCommand() {
        PlayerMock a = admin();
        a.performCommand("worlds delete world");
        assertTrue(drain(a).contains("not a world managed"));
        a.performCommand("worlds confirm world");
        assertNotNull(server.getWorld("world"));
    }

    @Test
    void teleportCommandMovesYouOrAnotherPlayer() {
        PlayerMock a = admin();
        a.performCommand("worlds create arena");
        a.performCommand("worlds tp arena");
        server.getScheduler().performTicks(2);
        assertEquals("arena", a.getWorld().getName());
        PlayerMock b = server.addPlayer("Bob");
        a.performCommand("worlds tp world Bob");
        a.performCommand("worlds tp arena Bob");
        server.getScheduler().performTicks(2);
        assertEquals("arena", b.getWorld().getName());
        a.performCommand("worlds tp nowhere");
        assertTrue(drain(a).contains("not loaded"));
    }

    @Test
    void settingsCommandsChangeTheWorld() {
        PlayerMock a = admin();
        a.performCommand("worlds create arena");
        a.performCommand("worlds difficulty arena peaceful");
        a.performCommand("worlds pvp arena off");
        a.performCommand("worlds autoload arena off");
        World w = server.getWorld("arena");
        assertEquals(Difficulty.PEACEFUL, w.getDifficulty());
        assertFalse(w.getPVP());
        assertFalse(plugin.manager().managed("arena").orElseThrow().autoload());
        a.performCommand("worlds difficulty arena brutal");
        assertEquals(Difficulty.PEACEFUL, w.getDifficulty());
    }

    // ------------------------------------------------------------------ menus

    @Test
    void theWorldListShowsManagedAndServerWorlds() {
        PlayerMock a = admin();
        a.performCommand("worlds create arena");
        a.performCommand("worlds");
        assertInstanceOf(WorldsMenu.class, holder(a));
        assertTrue(slotNamed(a, "arena") >= 0);
        assertTrue(slotNamed(a, "world") >= 0);
        assertTrue(slotNamed(a, "New world") >= 0, "admins see the create button");
    }

    @Test
    void playersSeeTheListButNoCreateButton() {
        PlayerMock a = admin();
        a.performCommand("worlds create arena");
        PlayerMock p = server.addPlayer("Plain");
        p.performCommand("worlds");
        assertInstanceOf(WorldsMenu.class, holder(p));
        assertEquals(-1, slotNamed(p, "New world"));
    }

    @Test
    void deleteInTheMenuNeedsYesAndTheTypedName() {
        PlayerMock a = admin();
        a.performCommand("worlds create arena");
        a.performCommand("worlds");
        click(a, "arena");
        assertInstanceOf(WorldMenu.class, holder(a));
        click(a, "Delete");
        assertInstanceOf(ConfirmMenu.class, holder(a));
        click(a, "Cancel");
        assertInstanceOf(WorldMenu.class, holder(a));
        assertNotNull(server.getWorld("arena"));

        click(a, "Delete");
        click(a, "Confirm");
        assertTrue(core.chatInput().isAwaiting(a), "yes alone does not delete: the name must be typed");
        assertNotNull(server.getWorld("arena"));
        assertTrue(core.chatInput().submit(a, "arenaa"));
        server.getScheduler().performTicks(2);
        assertNotNull(server.getWorld("arena"), "a wrong name changes nothing");
        assertTrue(plugin.manager().managed("arena").isPresent());

        a.performCommand("worlds");
        click(a, "arena");
        click(a, "Delete");
        click(a, "Confirm");
        assertTrue(core.chatInput().submit(a, "arena"));
        server.getScheduler().performTicks(2);
        assertNull(server.getWorld("arena"));
        assertFalse(Files.exists(access.folder("arena")));
        assertInstanceOf(WorldsMenu.class, holder(a), "back on the list, not on a world that is gone");
    }

    @Test
    void settingsButtonsInTheWorldMenuWork() {
        PlayerMock a = admin();
        a.performCommand("worlds create arena");
        a.performCommand("worlds");
        click(a, "arena");
        click(a, "Difficulty");
        assertEquals(Difficulty.HARD, plugin.manager().managed("arena").orElseThrow().spec().difficulty());
        click(a, "PvP");
        assertFalse(plugin.manager().managed("arena").orElseThrow().pvp());
        click(a, "Load at start");
        assertFalse(plugin.manager().managed("arena").orElseThrow().autoload());
        click(a, "Unload");
        assertNull(server.getWorld("arena"));
        int slot = -1;
        for (int i = 0; i < top(a).getSize(); i++) {
            if (name(top(a).getItem(i)).equals("Load")) {
                slot = i;
            }
        }
        assertTrue(slot >= 0, "the button now says Load");
        a.simulateInventoryClick(a.getOpenInventory(), ClickType.LEFT, slot);
        server.getScheduler().performTicks(1);
        assertNotNull(server.getWorld("arena"));
    }

    @Test
    void theCreateMenuBuildsTheRecipeFromClicksAndChat() {
        PlayerMock a = admin();
        a.performCommand("worlds");
        click(a, "New world");
        assertInstanceOf(CreateMenu.class, holder(a));
        click(a, "Create world");
        assertTrue(drain(a).contains("name first"), "no name, no world");
        click(a, "Type");
        click(a, "Dimension");
        click(a, "Difficulty");
        click(a, "Structures");
        click(a, "Name");
        assertTrue(core.chatInput().submit(a, "Sky_Isles"));
        server.getScheduler().performTicks(2);
        click(a, "Seed");
        assertTrue(core.chatInput().submit(a, "1234"));
        server.getScheduler().performTicks(2);
        WorldSpec draft = ((CreateMenu) holder(a)).draft();
        assertEquals("sky_isles", draft.name());
        assertEquals(WorldKind.FLAT, draft.kind());
        assertEquals(World.Environment.NETHER, draft.environment());
        assertEquals(Difficulty.HARD, draft.difficulty());
        assertEquals(1234L, draft.seed());
        assertFalse(draft.structures());
        click(a, "Create world");
        assertNotNull(server.getWorld("sky_isles"));
        assertInstanceOf(WorldsMenu.class, holder(a));
    }

    @Test
    void aBadNameTypedInTheCreateMenuIsRejected() {
        PlayerMock a = admin();
        a.performCommand("worlds");
        click(a, "New world");
        click(a, "Name");
        assertTrue(core.chatInput().submit(a, "no way!"));
        server.getScheduler().performTicks(2);
        assertNull(((CreateMenu) holder(a)).draft());
    }
}
