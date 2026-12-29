package dev.nexus.claims;

import dev.nexus.claims.menu.ClaimMapMenu;
import dev.nexus.claims.menu.ClaimMenu;
import dev.nexus.claims.menu.ClaimsMenu;
import dev.nexus.claims.menu.FlagsMenu;
import dev.nexus.claims.menu.MemberMenu;
import dev.nexus.claims.menu.MembersMenu;
import dev.nexus.core.NexusCore;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import org.bukkit.ExplosionResult;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.command.Command;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusClaimsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusClaims plugin;
    private TestEconomy economy;
    private World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusClaims.class);
        // The shipped prices and upkeep are tested on their own; these tests are about claiming itself.
        plugin.settingsFile().set("claims.cost-per-chunk", 0);
        plugin.settingsFile().set("claim-blocks.buy-price", 0);
        plugin.settingsFile().set("upkeep.enabled", false);
        plugin.settingsFile().save();
        plugin.reload();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    /** Purchases of claim blocks finish on the money journal's own thread: wait (briefly) for the reply to reach the player. */
    private String waitForMessages(PlayerMock p, String expected) throws Exception {
        StringBuilder seen = new StringBuilder();
        for (int i = 0; i < 100 && !seen.toString().contains(expected); i++) {
            Thread.sleep(20);
            settle();
            seen.append(drain(p));
        }
        return seen.toString();
    }

    private void settle() throws Exception {
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        settle();
        drain(p);
        return p;
    }

    /** Puts the player in the middle of chunk (cx, cz). */
    private void moveTo(PlayerMock p, int cx, int cz) {
        p.teleport(new Location(world, (cx << 4) + 8, 64, (cz << 4) + 8));
        drain(p);
    }

    private Block block(int cx, int cz) {
        return world.getBlockAt((cx << 4) + 3, 64, (cz << 4) + 3);
    }

    private static String drain(PlayerMock player) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = player.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private static String drain(ConsoleCommandSenderMock console) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = console.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private String run(PlayerMock p, String command) {
        p.performCommand(command);
        server.getScheduler().performTicks(1);
        return drain(p);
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

    private void click(PlayerMock p, int slot) {
        assertTrue(slot >= 0, "slot exists");
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, slot);
        server.getScheduler().performTicks(1);
    }

    private void click(PlayerMock p, String itemName) {
        click(p, slotNamed(p, itemName));
    }

    private boolean breakCancelled(PlayerMock p, Block b) {
        BlockBreakEvent e = new BlockBreakEvent(b, p);
        server.getPluginManager().callEvent(e);
        return e.isCancelled();
    }

    private boolean rightClickCancelled(PlayerMock p, Block b, ItemStack hand) {
        PlayerInteractEvent e = new PlayerInteractEvent(p, Action.RIGHT_CLICK_BLOCK, hand, b, BlockFace.UP);
        server.getPluginManager().callEvent(e);
        return e.useInteractedBlock() == org.bukkit.event.Event.Result.DENY;
    }

    private void setConfig(String path, Object value) {
        plugin.settingsFile().set(path, value);
        plugin.settingsFile().save();
        plugin.reload();
    }

    // ------------------------------------------------------------------ claiming

    @Test
    void claimExtendAndLimits() throws Exception {
        setConfig("claims.default-chunk-limit", 3);
        setConfig("claims.default-claim-limit", 2);
        PlayerMock alice = join("Alice");
        moveTo(alice, 0, 0);
        assertTrue(run(alice, "claim").contains("Chunk claimed"));
        Claim first = plugin.claims().claimAt(new ChunkPos("world", 0, 0));
        assertNotNull(first);
        assertTrue(first.isOwnedBy(alice.getUniqueId()));
        assertEquals("Claim 1", first.name());

        moveTo(alice, 0, 0);
        assertTrue(run(alice, "claim here").contains("already own"));

        moveTo(alice, 1, 0);
        assertTrue(run(alice, "claim").contains("added to Claim 1"));
        assertSame(first, plugin.claims().claimAt(new ChunkPos("world", 1, 0)));
        assertEquals(2, first.chunks().size());

        moveTo(alice, 10, 10);
        assertTrue(run(alice, "claim").contains("Chunk claimed"));
        assertEquals(2, plugin.claims().claimsOf(alice.getUniqueId()).size());

        moveTo(alice, 20, 20);
        String limit = run(alice, "claim");
        assertTrue(limit.contains("limit of 3 chunks"), limit);
        assertEquals(3, plugin.claims().chunkCount(alice.getUniqueId()));

        // Raise the chunk limit; the claim-count limit (2) now blocks a third separate claim.
        setConfig("claims.default-chunk-limit", 10);
        moveTo(alice, 20, 20);
        assertTrue(run(alice, "claim").contains("at most 2 separate claims"));
        // ...but touching an existing claim is fine.
        moveTo(alice, 10, 11);
        assertTrue(run(alice, "claim").contains("added to"));

        // Permission-based limit beats the default.
        alice.addAttachment(plugin, "nexusclaims.claims.5", true);
        moveTo(alice, 20, 20);
        assertTrue(run(alice, "claim").contains("Chunk claimed"));
    }

    @Test
    void othersLandAndBuffer() throws Exception {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        moveTo(alice, 0, 0);
        run(alice, "claim");
        moveTo(bob, 0, 0);
        assertTrue(run(bob, "claim").contains("belongs to Alice"));
        moveTo(bob, 1, 1);
        assertTrue(run(bob, "claim").contains("Too close"));
        moveTo(bob, 2, 0);
        assertTrue(run(bob, "claim").contains("Chunk claimed"));
        // Disabled world
        setConfig("claims.disabled-worlds", List.of("world"));
        moveTo(bob, 30, 30);
        assertTrue(run(bob, "claim").contains("can't claim land in this world"));
    }

    @Test
    void costAndRefund() throws Exception {
        setConfig("claims.cost-per-chunk", 100.0);
        setConfig("claims.refund-percent", 50.0);
        PlayerMock alice = join("Alice");
        economy.balances.put(alice.getUniqueId(), 150.0);
        moveTo(alice, 0, 0);
        assertTrue(run(alice, "claim").contains("Chunk claimed"));
        assertEquals(50.0, economy.balances.get(alice.getUniqueId()), 0.001);
        moveTo(alice, 1, 0);
        assertTrue(run(alice, "claim").contains("can't afford"));
        assertNull(plugin.claims().claimAt(new ChunkPos("world", 1, 0)));
        moveTo(alice, 0, 0);
        String out = run(alice, "unclaim");
        assertTrue(out.contains("deleted"), out);
        assertTrue(out.contains("Refunded"), out);
        assertEquals(100.0, economy.balances.get(alice.getUniqueId()), 0.001);
        assertTrue(plugin.claims().claimsOf(alice.getUniqueId()).isEmpty());
    }

    @Test
    void areaClaimIsAllOrNothing() throws Exception {
        setConfig("claims.cost-per-chunk", 10.0);
        setConfig("claims.default-chunk-limit", 12);
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        economy.balances.put(alice.getUniqueId(), 1000.0);
        economy.balances.put(bob.getUniqueId(), 100.0);
        moveTo(bob, 10, 10);
        assertTrue(run(bob, "claim").contains("Chunk claimed"));
        java.util.List<ChunkPos> nearBob = new java.util.ArrayList<>();
        for (int x = 7; x <= 9; x++) {
            nearBob.add(new ChunkPos("world", x, 10));
        }
        // touches Bob's buffer: nothing claimed, nothing paid
        var blocked = plugin.claims().claimArea(alice, nearBob);
        assertEquals(ClaimResult.TOO_CLOSE, blocked.problem());
        assertNull(plugin.claims().claimAt(new ChunkPos("world", 7, 10)));
        assertEquals(1000.0, economy.balances.get(alice.getUniqueId()), 0.001);
        // a 3x3 area next to an own chunk: one claim, paid once for the 8 new chunks
        moveTo(alice, 0, 0);
        assertTrue(run(alice, "claim").contains("Chunk claimed"));
        java.util.List<ChunkPos> square = new java.util.ArrayList<>();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                square.add(new ChunkPos("world", x, z));
            }
        }
        var preview = plugin.claims().checkArea(alice, square);
        assertNull(preview.problem());
        assertEquals(8, preview.toClaim().size());
        assertEquals(1, preview.alreadyYours());
        assertEquals(80.0, preview.cost(), 0.001);
        assertNull(plugin.claims().claimAt(new ChunkPos("world", 1, 1)), "a preview changes nothing");
        var done = plugin.claims().claimArea(alice, square);
        assertNull(done.problem());
        settle();
        assertEquals(1, plugin.claims().claimsOf(alice.getUniqueId()).size(), "the area joined the existing claim");
        assertEquals(9, plugin.claims().chunkCount(alice.getUniqueId()));
        assertEquals(910.0, economy.balances.get(alice.getUniqueId()), 0.001);
        // over the chunk limit (12): refused as a whole
        java.util.List<ChunkPos> row = new java.util.ArrayList<>();
        for (int x = 2; x <= 5; x++) {
            row.add(new ChunkPos("world", x, 0));
        }
        var tooMany = plugin.claims().claimArea(alice, row);
        assertEquals(ClaimResult.CHUNK_LIMIT, tooMany.problem());
        assertNull(plugin.claims().claimAt(new ChunkPos("world", 2, 0)));
        assertEquals(910.0, economy.balances.get(alice.getUniqueId()), 0.001);
        // without WorldEdit the command says so
        assertTrue(run(alice, "claim selection").contains("needs WorldEdit"));
    }

    @Test
    void mapRectanglesMergeChunks() throws Exception {
        PlayerMock alice = join("Alice");
        plugin.claims().update(plugin.claims().settings());
        java.util.List<ChunkPos> l = new java.util.ArrayList<>();
        // an L shape: 3x2 block plus one chunk sticking out
        for (int x = 0; x <= 2; x++) {
            for (int z = 0; z <= 1; z++) {
                l.add(new ChunkPos("world", x, z));
            }
        }
        l.add(new ChunkPos("world", 0, 2));
        assertNull(plugin.claims().claimArea(alice, l).problem());
        Claim c = plugin.claims().claimAt(new ChunkPos("world", 0, 0));
        var rects = ClaimMapMarkers.rectangles(c);
        assertEquals(2, rects.size(), "a 3x2 block and the extra chunk");
        double area = 0;
        for (double[] r : rects) {
            area += (r[2] - r[0]) * (r[3] - r[1]);
        }
        assertEquals(7 * 256, area, 0.001);
        assertTrue(rects.stream().anyMatch(r -> r[0] == 0 && r[1] == 0 && r[2] == 48 && r[3] == 32));
    }

    // ------------------------------------------------------------------ protection

    @Test
    void buildProtectionAndTrustLevels() throws Exception {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        moveTo(alice, 0, 0);
        run(alice, "claim");
        Block b = block(0, 0);
        b.setType(Material.STONE);
        assertFalse(breakCancelled(alice, b));
        assertTrue(breakCancelled(bob, b));
        assertFalse(breakCancelled(bob, block(5, 5)), "wilderness is free");

        assertTrue(run(alice, "trust Bob access").contains("Bob now has Access trust"));
        assertTrue(drain(bob).contains("gave you Access trust"));
        assertTrue(breakCancelled(bob, b), "access can't build");
        Block door = world.getBlockAt(5, 64, 5);
        door.setType(Material.OAK_DOOR);
        assertFalse(rightClickCancelled(bob, door, null), "access can use doors");
        Block chest = world.getBlockAt(6, 64, 6);
        chest.setType(Material.CHEST);
        assertTrue(rightClickCancelled(bob, chest, null), "access can't open chests");

        run(alice, "claim trust Bob container");
        assertFalse(rightClickCancelled(bob, chest, null));
        assertTrue(breakCancelled(bob, b));

        run(alice, "trust Bob");
        assertFalse(breakCancelled(bob, b), "build is the default level of /trust");
        assertEquals(TrustLevel.BUILD, plugin.claims().claimAt(b.getLocation()).levelOf(bob.getUniqueId()));

        assertTrue(run(alice, "untrust Bob").contains("no longer trusted"));
        assertTrue(breakCancelled(bob, b));
        assertTrue(run(alice, "untrust Bob").contains("isn't trusted"));

        // Build items (bone meal) on a non-interactive block need BUILD.
        Block grass = world.getBlockAt(7, 64, 7);
        grass.setType(Material.GRASS_BLOCK);
        assertTrue(rightClickCancelled(bob, grass, ItemStack.of(Material.BONE_MEAL)));
        // Crafting tables are always allowed.
        Block table = world.getBlockAt(8, 64, 8);
        table.setType(Material.CRAFTING_TABLE);
        assertFalse(rightClickCancelled(bob, table, null));
    }

    @Test
    void stationsNeedContainerTrustEvenOnOpenBlocks() throws Exception {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        moveTo(alice, 0, 0);
        run(alice, "claim");
        Block board = world.getBlockAt(5, 64, 5);
        board.setType(Material.STONECUTTER); // anyone may click it, but not use a station on it
        assertFalse(stationAllowed(bob, board));
        assertTrue(stationAllowed(alice, board));
        run(alice, "claim trust Bob container");
        assertTrue(stationAllowed(bob, board));
        assertTrue(stationAllowed(bob, block(5, 5)), "unclaimed land");
    }

    private boolean stationAllowed(PlayerMock p, Block b) {
        return new dev.nexus.core.event.StationUseEvent(p, b).callEvent();
    }

    @Test
    void managersAndPublicFlags() throws Exception {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        PlayerMock carol = join("Carol");
        moveTo(alice, 0, 0);
        run(alice, "claim");
        run(alice, "trust Bob manager");
        moveTo(bob, 0, 0);
        assertTrue(run(bob, "trust Carol container").contains("Carol now has Container"));
        assertTrue(run(bob, "trust Carol manager").contains("can't do that"), "managers can't make managers");
        assertTrue(run(bob, "claim delete").contains("can't do that"));
        assertFalse(holder(bob) instanceof ConfirmMenu, "managers can't delete");

        Block chest = world.getBlockAt(6, 64, 6);
        chest.setType(Material.CHEST);
        PlayerMock dave = join("Dave");
        assertTrue(rightClickCancelled(dave, chest, null));
        assertTrue(run(bob, "claim flag public-containers true").contains("is now on"));
        assertFalse(rightClickCancelled(dave, chest, null));
        assertTrue(run(bob, "claim flag explosions true").contains("Only staff"));
        assertTrue(run(bob, "claim flag nonsense").contains("Unknown flag"));
    }

    @Test
    void pvpExplosionsAndLiquids() throws Exception {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        moveTo(alice, 0, 0);
        run(alice, "claim");
        moveTo(bob, 0, 0);
        EntityDamageByEntityEvent hit = new EntityDamageByEntityEvent(bob, alice, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 2.0);
        server.getPluginManager().callEvent(hit);
        assertTrue(hit.isCancelled(), "pvp is off by default");
        run(alice, "claim flag pvp true");
        EntityDamageByEntityEvent hit2 = new EntityDamageByEntityEvent(bob, alice, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 2.0);
        server.getPluginManager().callEvent(hit2);
        assertFalse(hit2.isCancelled());

        List<Block> blocks = new ArrayList<>(List.of(block(0, 0), block(5, 5)));
        EntityExplodeEvent boom = new EntityExplodeEvent(bob, block(0, 0).getLocation(), blocks, 1f, ExplosionResult.DESTROY);
        server.getPluginManager().callEvent(boom);
        assertEquals(List.of(block(5, 5)), boom.blockList(), "claimed blocks are removed from the explosion");

        // Water flowing from the wilderness (chunk -1) into the claim (chunk 0) is stopped; inside the claim it isn't.
        BlockFromToEvent in = new BlockFromToEvent(world.getBlockAt(-1, 64, 3), world.getBlockAt(0, 64, 3));
        server.getPluginManager().callEvent(in);
        assertTrue(in.isCancelled());
        BlockFromToEvent inside = new BlockFromToEvent(world.getBlockAt(3, 64, 3), world.getBlockAt(4, 64, 3));
        server.getPluginManager().callEvent(inside);
        assertFalse(inside.isCancelled());
    }

    @Test
    void adminBypassAndServerClaims() throws Exception {
        PlayerMock alice = join("Alice");
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        moveTo(alice, 0, 0);
        run(alice, "claim");
        Block b = block(0, 0);
        assertTrue(breakCancelled(admin, b), "ops are protected against until they bypass");
        assertTrue(run(admin, "claim bypass").contains("Bypass on"));
        assertFalse(breakCancelled(admin, b));
        run(admin, "claim bypass");
        assertTrue(breakCancelled(admin, b));
        assertTrue(run(alice, "claim bypass").contains("permission"));

        moveTo(admin, 5, 5);
        assertTrue(run(admin, "claim admin").contains("Chunk claimed"));
        Claim server = plugin.claims().claimAt(new ChunkPos("world", 5, 5));
        assertTrue(server.isServerClaim());
        assertEquals("Server", plugin.ownerName(server));
        assertTrue(breakCancelled(alice, block(5, 5)));
        // Admins can unclaim anyone's chunk.
        moveTo(admin, 0, 0);
        assertTrue(run(admin, "unclaim").contains("deleted"));
        assertNull(plugin.claims().claimAt(new ChunkPos("world", 0, 0)));
    }

    // ------------------------------------------------------------------ storage

    @Test
    void claimsSurviveReload() throws Exception {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        moveTo(alice, 0, 0);
        run(alice, "claim");
        moveTo(alice, 0, 1);
        run(alice, "claim");
        run(alice, "claim rename My Base");
        run(alice, "trust Bob container");
        run(alice, "claim flag pvp true");
        settle();

        ClaimRepository fresh = new ClaimRepository(core.database(), plugin.getLogger());
        List<Claim> loaded = fresh.loadAll(plugin.claims().settings().defaultFlags());
        assertEquals(1, loaded.size());
        Claim c = loaded.get(0);
        assertEquals("My Base", c.name());
        assertEquals(2, c.chunks().size());
        assertEquals(TrustLevel.CONTAINER, c.levelOf(bob.getUniqueId()));
        assertTrue(c.flag(ClaimFlag.PVP));
        assertFalse(c.flag(ClaimFlag.EXPLOSIONS));

        run(alice, "claim delete");
        assertInstanceOf(ConfirmMenu.class, holder(alice));
        click(alice, "Confirm");
        settle();
        assertTrue(fresh.loadAll(plugin.claims().settings().defaultFlags()).isEmpty());
    }

    // ------------------------------------------------------------------ menus

    @Test
    void claimMenusFlagsAndMembers() throws Exception {
        PlayerMock alice = join("Alice");
        join("Bob");
        moveTo(alice, 0, 0);
        run(alice, "claim");
        run(alice, "claims");
        assertInstanceOf(ClaimsMenu.class, holder(alice));
        click(alice, "Claim 1");
        assertInstanceOf(ClaimMenu.class, holder(alice));

        click(alice, "Flags");
        assertInstanceOf(FlagsMenu.class, holder(alice));
        Claim c = plugin.claims().claimAt(new ChunkPos("world", 0, 0));
        assertFalse(c.flag(ClaimFlag.PVP));
        click(alice, "PvP");
        assertTrue(c.flag(ClaimFlag.PVP));
        click(alice, "Back");
        assertInstanceOf(ClaimMenu.class, holder(alice));

        click(alice, "Trusted players");
        assertInstanceOf(MembersMenu.class, holder(alice));
        click(alice, "Trust a player");
        core.chatInput().submit(alice, "Bob");
        server.getScheduler().performTicks(2);
        PlayerMock bob = (PlayerMock) server.getPlayerExact("Bob");
        assertEquals(TrustLevel.BUILD, c.levelOf(bob.getUniqueId()));
        assertInstanceOf(MembersMenu.class, holder(alice));
        click(alice, "Bob");
        assertInstanceOf(MemberMenu.class, holder(alice));
        click(alice, "Container");
        assertEquals(TrustLevel.CONTAINER, c.levelOf(bob.getUniqueId()));
        click(alice, "Remove trust");
        assertNull(c.levelOf(bob.getUniqueId()));
        assertInstanceOf(MembersMenu.class, holder(alice));

        click(alice, "Back");
        click(alice, "Rename");
        core.chatInput().submit(alice, "Farm");
        server.getScheduler().performTicks(2);
        assertEquals("Farm", c.name());
        assertInstanceOf(ClaimMenu.class, holder(alice));

        click(alice, "Delete claim");
        assertInstanceOf(ConfirmMenu.class, holder(alice));
        click(alice, "Confirm");
        assertTrue(plugin.claims().claimsOf(alice.getUniqueId()).isEmpty());
        assertInstanceOf(ClaimsMenu.class, holder(alice));
    }

    @Test
    void mapClaimsWildernessAndOpensOwnClaims() throws Exception {
        PlayerMock alice = join("Alice");
        moveTo(alice, 0, 0);
        run(alice, "claim map");
        ClaimMapMenu map = assertInstanceOf(ClaimMapMenu.class, holder(alice));
        // Centre slot of the 9x5 map is row 2, column 4 = slot 22: the player's chunk.
        assertEquals(new ChunkPos("world", 0, 0), map.chunkAt(22));
        assertEquals(new ChunkPos("world", 1, -1), map.chunkAt(14));
        assertTrue(name(top(alice).getItem(22)).contains("Wilderness"));
        click(alice, 22);
        assertNotNull(plugin.claims().claimAt(new ChunkPos("world", 0, 0)));
        assertTrue(name(top(alice).getItem(22)).contains("Claim 1"));
        click(alice, 23); // chunk (1, 0) joins the claim
        assertEquals(2, plugin.claims().claimAt(new ChunkPos("world", 0, 0)).chunks().size());
        click(alice, "East");
        assertEquals(new ChunkPos("world", 4, 0), map.chunkAt(22));
        click(alice, "Back to you");
        click(alice, 22);
        assertInstanceOf(ClaimMenu.class, holder(alice));
    }

    // ------------------------------------------------------------------ commands

    @Test
    void consoleInfoHelpAndCompletion() throws Exception {
        PlayerMock alice = join("Alice");
        moveTo(alice, 0, 0);
        run(alice, "claim");
        String info = run(alice, "claim info");
        assertTrue(info.contains("Owner: Alice"), info);
        moveTo(alice, 9, 9);
        assertTrue(run(alice, "claim info").contains("wilderness"));
        assertTrue(run(alice, "claim help").contains("/claim here"));

        ConsoleCommandSenderMock console = server.getConsoleSender();
        server.dispatchCommand(console, "claim list Alice");
        settle();
        String list = drain(console);
        assertTrue(list.contains("Claims of Alice: 1 claims, 1 chunks"), list);
        server.dispatchCommand(console, "claim here");
        assertTrue(drain(console).contains("player"));
        server.dispatchCommand(console, "claim reload");
        assertTrue(drain(console).contains("reloaded"));

        Command cmd = server.getCommandMap().getCommand("claim");
        assertNotNull(cmd);
        assertTrue(cmd.tabComplete(alice, "claim", new String[]{"flag", ""}).contains("public-containers"));
        assertTrue(cmd.tabComplete(alice, "claim", new String[]{"trust", "x", ""}).contains("manager"));
        Command trust = server.getCommandMap().getCommand("trust");
        assertNotNull(trust);
        assertTrue(run(alice, "trust").contains("Usage"));
        moveTo(alice, 0, 0);
        alice.performCommand("trust Nobody123");
        settle();
        assertTrue(drain(alice).contains("Nobody123"));
    }
    @Test
    void mobGriefingSpawningAndBorderMessages() throws Exception {
        PlayerMock alice = join("Alice");
        moveTo(alice, 0, 0);
        run(alice, "claim");
        org.bukkit.entity.Enderman enderman = (org.bukkit.entity.Enderman) world.spawnEntity(
                new Location(world, 4, 64, 4), org.bukkit.entity.EntityType.ENDERMAN);
        Block grass = world.getBlockAt(4, 64, 4);
        grass.setType(Material.GRASS_BLOCK);
        org.bukkit.event.entity.EntityChangeBlockEvent grief = new org.bukkit.event.entity.EntityChangeBlockEvent(
                enderman, grass, Material.AIR.createBlockData());
        server.getPluginManager().callEvent(grief);
        assertTrue(grief.isCancelled(), "mob griefing is off by default");

        org.bukkit.entity.Zombie zombie = (org.bukkit.entity.Zombie) world.spawnEntity(
                new Location(world, 5, 64, 5), org.bukkit.entity.EntityType.ZOMBIE);
        org.bukkit.event.entity.CreatureSpawnEvent spawn = new org.bukkit.event.entity.CreatureSpawnEvent(
                zombie, org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.NATURAL);
        server.getPluginManager().callEvent(spawn);
        assertFalse(spawn.isCancelled(), "monsters spawn by default");
        run(alice, "claim flag mob-spawning false");
        org.bukkit.event.entity.CreatureSpawnEvent spawn2 = new org.bukkit.event.entity.CreatureSpawnEvent(
                zombie, org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.NATURAL);
        server.getPluginManager().callEvent(spawn2);
        assertTrue(spawn2.isCancelled());

        // Walking out of and into the claim (chat mode so the test can read it).
        setConfig("visuals.enter-leave-display", "chat");
        PlayerMock bob = join("Bob");
        bob.teleport(new Location(world, 40, 64, 40));
        drain(bob);
        bob.simulatePlayerMove(new Location(world, 8, 64, 8));
        assertTrue(drain(bob).contains("Entering Claim 1"));
        bob.simulatePlayerMove(new Location(world, 40, 64, 8));
        assertTrue(drain(bob).contains("Leaving Claim 1"));
    }

    // ------------------------------------------------------------------ Phase 3: claim blocks, transfer, staff, imports

    @Test
    void claimBlocksFromPlaytimeBonusAndBuying() throws Exception {
        setConfig("claims.default-chunk-limit", 2);
        setConfig("claims.buffer-chunks", 0);
        setConfig("claim-blocks.chunks-per-hour", 1);
        setConfig("claim-blocks.max-earned", 3);
        setConfig("claim-blocks.buy-price", 100);
        setConfig("claim-blocks.max-bought", 4);
        PlayerMock p = join("Alice");
        long[] played = {0};
        plugin.claims().setPlaytime(pl -> played[0]);
        assertEquals(2, plugin.claims().chunkLimit(p));
        played[0] = 2 * 3600 + 1800; // 2.5 hours: 2 chunks earned
        assertEquals(4, plugin.claims().chunkLimit(p));
        played[0] = 100 * 3600;
        assertEquals(5, plugin.claims().chunkLimit(p), "earned chunks stop at max-earned");

        // Staff bonus, also for offline players.
        ConsoleCommandSenderMock console = server.getConsoleSender();
        server.dispatchCommand(console, "claim bonus Alice add 3");
        settle();
        assertTrue(drain(console).contains("now has 3 bonus"));
        assertEquals(8, plugin.claims().chunkLimit(p));
        server.dispatchCommand(console, "claim bonus Alice take 5");
        settle();
        assertEquals(0, plugin.claims().extraChunks(p.getUniqueId())[0], "never below 0");
        server.dispatchCommand(console, "claim bonus Alice set 1");
        settle();
        assertEquals(6, plugin.claims().chunkLimit(p));

        // Buying.
        economy.balances.put(p.getUniqueId(), 1000.0);
        p.performCommand("claim buy 3");
        String bought = waitForMessages(p, "Bought 3 claim chunk(s)");
        assertTrue(bought.contains("Bought 3 claim chunk(s)"), bought);
        assertEquals(700.0, economy.balances.get(p.getUniqueId()), 0.001);
        assertEquals(9, plugin.claims().chunkLimit(p));
        p.performCommand("claim buy 2");
        settle();
        assertTrue(drain(p).contains("at most 4"));
        assertEquals(700.0, economy.balances.get(p.getUniqueId()), 0.001, "nothing charged");

        String out = run(p, "claim blocks");
        assertTrue(out.contains("0 used of 9") && out.contains("Base: 2") && out.contains("Playtime: +3")
                && out.contains("Bonus: +1") && out.contains("Bought: +3"), out);
        // The limit is used when claiming.
        for (int i = 0; i < 9; i++) {
            moveTo(p, i, 40);
            assertTrue(plugin.claims().claim(p, ChunkPos.of(p.getLocation())).success());
        }
        moveTo(p, 9, 40);
        assertEquals(ClaimResult.CHUNK_LIMIT, plugin.claims().claim(p, ChunkPos.of(p.getLocation())));

        // Stored: read back after a rejoin.
        p.disconnect();
        settle();
        int[] stored = plugin.claims().repository().loadPlayer(p.getUniqueId()).get(5, TimeUnit.SECONDS);
        assertEquals(1, stored[0]);
        assertEquals(3, stored[1]);
        PlayerMock again = server.addPlayer("Bob");
        server.dispatchCommand(console, "claim blocks Alice");
        settle();
        settle();
        settle();
        assertTrue(drain(console).contains("bonus +1, bought +3"));
        assertFalse(run(again, "claim bonus Alice add 5").contains("now has"), "players can't give bonus chunks");
    }

    @Test
    void transferClaims() throws Exception {
        setConfig("claims.buffer-chunks", 0);
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        moveTo(alice, 0, 0);
        run(alice, "claim");
        Claim c = plugin.claims().claimAt(ChunkPos.of(alice.getLocation()));
        run(alice, "trust Bob build");
        assertEquals(TrustLevel.BUILD, c.levelOf(bob.getUniqueId()));

        // Owner gives it to Bob, after confirming.
        run(alice, "claim transfer Bob");
        server.getScheduler().performTicks(2);
        assertInstanceOf(ConfirmMenu.class, holder(alice));
        click(alice, "Confirm");
        assertTrue(drain(alice).contains("now belongs to Bob"));
        assertTrue(drain(bob).contains("Alice gave you the claim"));
        assertTrue(c.isOwnedBy(bob.getUniqueId()));
        assertNull(c.levelOf(bob.getUniqueId()), "the new owner is no longer a member");
        assertTrue(breakCancelled(alice, block(0, 0)), "the old owner lost access");
        settle();
        plugin.claims().loadAll();
        assertTrue(plugin.claims().claimAt(new ChunkPos("world", 0, 0)).isOwnedBy(bob.getUniqueId()), "saved");

        // Limits of the receiver count; offline receivers are refused for players.
        moveTo(alice, 5, 5);
        run(alice, "claim");
        Claim second = plugin.claims().claimAt(ChunkPos.of(alice.getLocation()));
        setConfig("claims.default-claim-limit", 1);
        assertEquals(ClaimResult.TARGET_LIMIT, plugin.claims().transfer(alice, second, bob.getUniqueId(), "Bob"));
        PlayerMock carol = join("Carol");
        carol.disconnect();
        assertEquals(ClaimResult.TARGET_OFFLINE, plugin.claims().transfer(alice, second, carol.getUniqueId(), "Carol"));
        assertEquals(ClaimResult.NO_PERMISSION, plugin.claims().transfer(bob, second, bob.getUniqueId(), "Bob"));
        assertEquals(ClaimResult.NO_PERMISSION, plugin.claims().transfer(alice, second, null, null), "only staff make server claims");
        // Staff: any player, no limits, or the server.
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        assertEquals(ClaimResult.TRANSFERRED, plugin.claims().transfer(admin, second, carol.getUniqueId(), "Carol"));
        assertEquals(ClaimResult.TRANSFERRED, plugin.claims().transfer(admin, second, null, null));
        assertTrue(second.isServerClaim());
    }

    @Test
    void staffSeeEveryClaim() throws Exception {
        setConfig("claims.buffer-chunks", 0);
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        moveTo(alice, 0, 0);
        run(alice, "claim");
        moveTo(alice, 1, 0);
        run(alice, "claim");
        moveTo(bob, 10, 10);
        run(bob, "claim");
        assertFalse(holder(bob) instanceof dev.nexus.claims.menu.AdminClaimsMenu);
        run(bob, "claim all");
        assertFalse(holder(bob) instanceof dev.nexus.claims.menu.AdminClaimsMenu, "players can't");

        PlayerMock admin = join("Admin");
        admin.setOp(true);
        run(admin, "claim all");
        assertInstanceOf(dev.nexus.claims.menu.AdminClaimsMenu.class, holder(admin));
        assertEquals(10, slotNamed(admin, "Claim 1"), "largest first: Alice's two-chunk claim");
        String info = top(admin).getItem(4).lore().stream().map(TextFormatter::plain).reduce("", (a, b) -> a + b + "\n");
        assertTrue(info.contains("Claims: 2") && info.contains("Chunks: 3"), info);
        // Right-click teleports.
        admin.closeInventory();
        admin.teleport(new Location(world, 500, 64, 500));
        run(admin, "claim all");
        drain(admin);
        core.teleports().setExecutor((pl, loc) -> java.util.concurrent.CompletableFuture.completedFuture(pl.teleport(loc)));
        admin.simulateInventoryClick(admin.getOpenInventory(), ClickType.RIGHT, 10);
        server.getScheduler().performTicks(200);
        assertEquals(0, admin.getLocation().getBlockX() >> 4);
        String tp = drain(admin);
        assertTrue(tp.contains("Teleported to Claim 1"), tp);
        // Left-click manages.
        run(admin, "claim all Bob");
        assertInstanceOf(dev.nexus.claims.menu.AdminClaimsMenu.class, holder(admin));
        click(admin, 10);
        assertInstanceOf(ClaimMenu.class, holder(admin));
        assertTrue(name(top(admin).getItem(4)).contains("Claim 1"));
    }

    @Test
    void otherPluginsAreasCantBeClaimed() throws Exception {
        plugin.claims().addProtection(new ExternalProtection() {
            @Override
            public String name() {
                return "WorldGuard";
            }

            @Override
            public String overlap(World w, ChunkPos chunk) {
                return chunk.x() == 3 && chunk.z() == 3 ? "region spawn" : null;
            }
        });
        PlayerMock p = join("Alice");
        moveTo(p, 3, 3);
        assertTrue(run(p, "claim").contains("overlaps WorldGuard region spawn"));
        assertNull(plugin.claims().claimAt(new ChunkPos("world", 3, 3)));
        moveTo(p, 4, 3);
        assertTrue(run(p, "claim").contains("Claimed") || plugin.claims().claimAt(new ChunkPos("world", 4, 3)) != null);
        // Staff in bypass mode may.
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        run(admin, "claim bypass");
        moveTo(admin, 3, 3);
        assertEquals(ClaimResult.CLAIMED, plugin.claims().claimForServer(admin, new ChunkPos("world", 3, 3)));
        // A broken hook is logged and ignored, never blocks claiming.
        plugin.claims().clearProtections();
        plugin.claims().addProtection(new ExternalProtection() {
            @Override
            public String name() {
                return "Broken";
            }

            @Override
            public String overlap(World w, ChunkPos chunk) {
                throw new IllegalStateException("boom");
            }
        });
        moveTo(p, 20, 20);
        assertEquals(ClaimResult.CLAIMED, plugin.claims().claim(p, new ChunkPos("world", 20, 20)));
    }

    @Test
    void importGriefPreventionClaims(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws Exception {
        setConfig("compatibility.griefprevention.claim-data-folder", dir.toAbsolutePath().toString());
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        PlayerMock carol = join("Carol");
        // A Nexus claim already on chunk 2,0.
        setConfig("claims.buffer-chunks", 0);
        moveTo(carol, 2, 0);
        run(carol, "claim");
        java.nio.file.Files.writeString(dir.resolve("1.yml"), String.join("\n",
                "Lesser Boundary Corner: world;0;60;0",
                "Greater Boundary Corner: world;40;60;20",
                "Owner: " + alice.getUniqueId(),
                "Builders:", "- " + bob.getUniqueId(),
                "Containers: []",
                "Accessors:", "- public",
                "Managers: []",
                "Parent Claim ID: -1"));
        java.nio.file.Files.writeString(dir.resolve("2.yml"), String.join("\n",
                "Lesser Boundary Corner: world;-100;60;-100",
                "Greater Boundary Corner: world;-90;60;-90",
                "Owner: ''",
                "Builders: []", "Containers: []", "Accessors: []", "Managers: []",
                "Parent Claim ID: -1"));
        java.nio.file.Files.writeString(dir.resolve("3.yml"), String.join("\n",
                "Lesser Boundary Corner: world;2;60;2",
                "Greater Boundary Corner: world;5;60;5",
                "Owner: " + alice.getUniqueId(),
                "Builders: []", "Containers: []", "Accessors: []", "Managers: []",
                "Parent Claim ID: 1"));
        java.nio.file.Files.writeString(dir.resolve("4.yml"), "not: [valid");
        ConsoleCommandSenderMock console = server.getConsoleSender();

        // Preview first: nothing changes.
        server.dispatchCommand(console, "claim import griefprevention");
        Thread.sleep(300);
        settle();
        settle();
        String out = drain(console);
        assertTrue(out.contains("Preview") && out.contains("2 of 3") && out.contains("9 chunks") && out.contains("1 subdivisions"), out);
        assertNull(plugin.claims().claimAt(new ChunkPos("world", 0, 0)));

        server.dispatchCommand(console, "claim import griefprevention confirm");
        Thread.sleep(300);
        settle();
        settle();
        out = drain(console);
        assertTrue(out.contains("Imported 2 GriefPrevention claims (9 chunks)") && out.contains("1 unreadable"), out);
        Claim imported = plugin.claims().claimAt(new ChunkPos("world", 0, 0));
        assertNotNull(imported);
        assertTrue(imported.isOwnedBy(alice.getUniqueId()));
        assertEquals(5, imported.chunks().size(), "chunks 0-2 x 0-1, without Carol's chunk");
        assertTrue(plugin.claims().claimAt(new ChunkPos("world", 2, 0)).isOwnedBy(carol.getUniqueId()), "existing claim untouched");
        assertEquals(TrustLevel.BUILD, imported.levelOf(bob.getUniqueId()));
        assertTrue(imported.flag(ClaimFlag.PUBLIC_ACCESS));
        Claim server = plugin.claims().claimAt(new ChunkPos("world", -7, -7));
        assertNotNull(server);
        assertTrue(server.isServerClaim());

        // Running it again imports nothing twice.
        server.chunks();
        this.server.dispatchCommand(console, "claim import griefprevention confirm");
        Thread.sleep(300);
        settle();
        settle();
        out = drain(console);
        assertTrue(out.contains("Imported 0") && out.contains("2 imported before"), out);
        // Stored in the database.
        plugin.claims().loadAll();
        assertEquals(5, plugin.claims().claimAt(new ChunkPos("world", 1, 1)).chunks().size());
        assertEquals(TrustLevel.BUILD, plugin.claims().claimAt(new ChunkPos("world", 1, 1)).levelOf(bob.getUniqueId()));
    }
}
