package dev.nexus.homes;

import dev.nexus.core.NexusCore;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.IconPickerMenu;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.homes.menu.HomeOptionsMenu;
import dev.nexus.homes.menu.HomesMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusHomesTest {

    private ServerMock server;
    private NexusCore core;
    private NexusHomes homes;
    private WorldMock world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        core.teleports().setExecutor((player, location) -> CompletableFuture.completedFuture(player.teleport(location)));
        homes = MockBukkit.load(NexusHomes.class);
        dev.nexus.menus.NexusMenus.service().configure(0, ""); // no click cooldown between simulated clicks
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    /** Puts the player at x/z standing on a stone block so the teleport safety check passes. */
    private Location ground(double x, double z) {
        world.getBlockAt((int) Math.floor(x), 63, (int) Math.floor(z)).setType(Material.STONE);
        return new Location(world, x, 64, z);
    }

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        settle();
        drain(p);
        return p;
    }

    private static String drain(PlayerMock player) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = player.nextComponentMessage()) != null) {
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

    private void click(PlayerMock p, int slot, ClickType type) {
        assertTrue(slot >= 0, "slot exists");
        p.simulateInventoryClick(p.getOpenInventory(), type, slot);
        server.getScheduler().performTicks(1);
    }

    private void click(PlayerMock p, String itemName) {
        click(p, slotNamed(p, itemName), ClickType.LEFT);
    }

    @Test
    void registersCommandsModuleAndPlaceholders() {
        for (String cmd : List.of("homes", "home", "sethome", "delhome", "nhomes", "h")) {
            assertNotNull(server.getCommandMap().getCommand(cmd), "/" + cmd + " registered");
        }
        assertTrue(core.modules().get("homes").isPresent());
        assertTrue(core.placeholders().namespaces().contains("homes"));
    }

    @Test
    void setTeleportRenameDeleteViaCommands() throws Exception {
        PlayerMock p = join("Alex");
        p.setLocation(ground(10.5, -20.5));
        p.performCommand("sethome base");
        assertTrue(drain(p).contains("Home base set"));
        settle();

        p.setLocation(ground(100, 100));
        p.performCommand("home base");
        server.getScheduler().performTicks(200); // core warm-up (default 3s)
        assertEquals(10, p.getLocation().getBlockX());
        assertEquals(-21, p.getLocation().getBlockZ());
        assertTrue(drain(p).contains("Welcome home to base"));

        // Cooldown (5 s) blocks an immediate second teleport.
        p.performCommand("home base");
        assertTrue(drain(p).contains("Please wait"));

        p.performCommand("homes rename base castle");
        assertTrue(drain(p).contains("renamed to castle"));
        assertTrue(homes.homes().home(p.getUniqueId(), "CASTLE").isPresent(), "names are case-insensitive");

        p.performCommand("delhome castle");
        assertTrue(drain(p).contains("Home castle deleted"));
        settle();

        // Persisted: reload from database after the cache is dropped.
        p.disconnect();
        settle();
        PlayerMock again = new PlayerMock(server, "Alex", p.getUniqueId());
        server.addPlayer(again);
        settle();
        assertTrue(homes.homes().homes(again.getUniqueId()).isEmpty());
    }

    @Test
    void homesArePersistedAcrossRejoin() throws Exception {
        PlayerMock p = join("Sam");
        p.performCommand("sethome a");
        p.performCommand("sethome b");
        p.performCommand("homes rename b c");
        settle();
        UUID id = p.getUniqueId();
        p.disconnect();
        settle();
        assertFalse(homes.homes().isLoaded(id));
        server.addPlayer(new PlayerMock(server, "Sam", id));
        settle();
        assertEquals(List.of("a", "c"), homes.homes().homes(id).stream().map(Home::name).toList());
    }

    @Test
    void validatesNamesLimitsAndOverwrite() throws Exception {
        PlayerMock p = join("Lim");
        p.performCommand("sethome bad name!"); // only the first argument counts -> "bad" is fine
        drain(p);
        p.performCommand("sethome sp@ce");
        assertTrue(drain(p).contains("isn't allowed"));
        p.performCommand("homes set help");
        assertTrue(drain(p).contains("isn't allowed"), "blocked name");
        p.performCommand("sethome two");
        p.performCommand("sethome three");
        drain(p);
        p.performCommand("sethome four");
        assertTrue(drain(p).contains("home limit of 3"));
        p.performCommand("sethome two"); // overwrite moves it
        assertTrue(drain(p).contains("moved"));

        p.addAttachment(homes, "nexushomes.limit.5", true);
        p.performCommand("sethome four");
        assertTrue(drain(p).contains("Home four set"));
        assertEquals(4, homes.homes().homes(p.getUniqueId()).size());
        assertEquals("4", core.placeholders().resolve(p, "homes_count"));
        assertEquals("5", core.placeholders().resolve(p, "homes_limit"));
        assertEquals("1", core.placeholders().resolve(p, "homes_remaining"));
    }

    @Test
    void consoleAndPermissionChecks() throws Exception {
        PlayerMock p = join("Perm");
        p.performCommand("sethome x");
        settle();
        drain(p);
        // Player can't view others without permission.
        PlayerMock other = join("Other");
        other.performCommand("homes others Perm");
        assertTrue(drain(other).contains("permission"));
        other.performCommand("homes list Perm");
        assertTrue(drain(other).contains("permission"));

        // Console can list anyone's homes and gets help without args.
        var console = server.getConsoleSender();
        server.dispatchCommand(console, "homes list Perm");
        settle();
        String out = drainConsole(console);
        assertTrue(out.contains("Homes of Perm (1)"), out);
        assertTrue(out.contains("x"));
        server.dispatchCommand(console, "sethome nope");
        assertTrue(drainConsole(console).contains("Only players"));
        server.dispatchCommand(console, "homes");
        assertTrue(drainConsole(console).contains("NexusHomes - commands"));
    }

    private static String drainConsole(org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock console) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = console.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    @Test
    void tabCompletion() throws Exception {
        PlayerMock p = join("Tab");
        p.performCommand("sethome alpha");
        p.performCommand("sethome beta");
        Command home = server.getCommandMap().getCommand("home");
        assertEquals(List.of("alpha"), home.tabComplete(p, "home", new String[]{"al"}));
        Command main = server.getCommandMap().getCommand("homes");
        List<String> subs = main.tabComplete(p, "homes", new String[]{""});
        assertTrue(subs.containsAll(List.of("set", "delete", "rename", "tp", "icon", "list")), subs.toString());
        assertFalse(subs.contains("others"), "admin sub hidden without permission");
        assertFalse(subs.contains("reload"));
        assertEquals(List.of("beta"), main.tabComplete(p, "homes", new String[]{"delete", "b"}));
    }

    @Test
    void menuFlowTeleportRenameIconMoveDelete() throws Exception {
        PlayerMock p = join("Gui");
        p.setLocation(ground(5, 5));
        p.performCommand("sethome base");
        drain(p);
        p.performCommand("homes");
        assertInstanceOf(HomesMenu.class, holder(p));
        int baseSlot = slotNamed(p, "base");
        assertEquals(Material.RED_BED, top(p).getItem(baseSlot).getType());
        assertTrue(name(top(p).getItem(4)).contains("Homes of Gui"));

        // Single click -> options (Bedrock-friendly).
        click(p, baseSlot, ClickType.LEFT);
        assertInstanceOf(HomeOptionsMenu.class, holder(p));

        // Icon picker -> choose a chest -> back to options showing the new icon.
        click(p, "Change icon");
        assertInstanceOf(IconPickerMenu.class, holder(p));
        click(p, "Chest");
        assertInstanceOf(HomeOptionsMenu.class, holder(p));
        assertEquals(Material.CHEST, homes.homes().home(p.getUniqueId(), "base").orElseThrow().icon());
        assertEquals(Material.CHEST, top(p).getItem(4).getType());

        // Rename through chat input.
        click(p, "Rename");
        assertTrue(core.chatInput().submit(p, "villa"));
        server.getScheduler().performTicks(1);
        assertInstanceOf(HomeOptionsMenu.class, holder(p));
        assertEquals("villa", ((HomeOptionsMenu) holder(p)).homeName());

        // Move here with confirmation.
        p.setLocation(ground(50, 50));
        click(p, "Move here");
        assertInstanceOf(ConfirmMenu.class, holder(p));
        click(p, "Confirm");
        assertEquals(50, (int) homes.homes().home(p.getUniqueId(), "villa").orElseThrow().location().x());

        // Back to list, then delete with confirmation -> cancel keeps it, confirm removes it.
        click(p, "Delete home");
        click(p, "Cancel");
        assertInstanceOf(HomeOptionsMenu.class, holder(p));
        assertTrue(homes.homes().home(p.getUniqueId(), "villa").isPresent());
        click(p, "Delete home");
        click(p, "Confirm");
        assertInstanceOf(HomesMenu.class, holder(p));
        assertTrue(homes.homes().homes(p.getUniqueId()).isEmpty());
        assertTrue(slotNamed(p, "No homes yet") >= 0);
        drain(p);

        // "Set a home here" button uses a chat prompt.
        click(p, "Set a home here");
        assertTrue(core.chatInput().submit(p, "fresh"));
        server.getScheduler().performTicks(1);
        assertTrue(homes.homes().home(p.getUniqueId(), "fresh").isPresent());
        assertInstanceOf(HomesMenu.class, holder(p));

        // Right-click on a home teleports straight away (Java shortcut).
        p.setLocation(ground(0, 0));
        click(p, slotNamed(p, "fresh"), ClickType.RIGHT);
        server.getScheduler().performTicks(200);
        assertEquals(50, p.getLocation().getBlockX());
    }

    @Test
    void menuItemsCannotBeTaken() throws Exception {
        PlayerMock p = join("Thief");
        p.performCommand("sethome base");
        p.performCommand("homes");
        int slot = slotNamed(p, "base");
        var event = p.simulateInventoryClick(p.getOpenInventory(), ClickType.SHIFT_LEFT, slot);
        assertTrue(event.isCancelled());
        assertTrue(p.getInventory().isEmpty());
    }

    @Test
    void adminManagesOtherPlayersHomes() throws Exception {
        PlayerMock owner = join("Owner");
        owner.setLocation(ground(1, 1));
        owner.performCommand("sethome farm");
        settle();
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        admin.performCommand("homes others Owner");
        settle();
        assertInstanceOf(HomesMenu.class, holder(admin));
        assertTrue(name(top(admin).getItem(4)).contains("Owner"));
        click(admin, slotNamed(admin, "farm"), ClickType.LEFT);
        click(admin, "Delete home");
        click(admin, "Confirm");
        assertTrue(homes.homes().homes(owner.getUniqueId()).isEmpty());

        // Offline player: loaded from the database on demand.
        owner.performCommand("sethome barn");
        settle();
        UUID ownerId = owner.getUniqueId();
        owner.disconnect();
        settle();
        admin.closeInventory();
        admin.performCommand("homes others Owner");
        settle(); // name lookup
        settle(); // homes load
        assertInstanceOf(HomesMenu.class, holder(admin));
        assertTrue(slotNamed(admin, "barn") >= 0);
        assertTrue(homes.homes().isLoaded(ownerId));
    }

    @Test
    void reloadAppliesConfigAndKeepsCommands() throws Exception {
        homes.settingsFile().set("homes.default-limit", 1);
        homes.settingsFile().save();
        PlayerMock p = join("Rel");
        p.setOp(true);
        p.performCommand("homes reload");
        assertTrue(drain(p).contains("reloaded"));
        p.setOp(false);
        p.performCommand("sethome one");
        p.performCommand("sethome two");
        assertTrue(drain(p).contains("home limit of 1"));
        assertNotNull(server.getCommandMap().getCommand("home"));
        assertTrue(core.modules().reload(core.modules().get("homes").orElseThrow()));
    }

    @Test
    void perWorldLimitsAndBlockedFromWorlds() throws Exception {
        WorldMock nether = server.addSimpleWorld("world_nether");
        WorldMock arena = server.addSimpleWorld("arena");
        homes.settingsFile().set("homes.default-limit", 5);
        homes.settingsFile().set("homes.world-limits.world_nether", 1);
        homes.settingsFile().set("teleport.blocked-from-worlds", List.of("arena"));
        homes.settingsFile().set("teleport.cooldown-seconds", 0);
        homes.settingsFile().set("teleport.delay-seconds", 0);
        homes.settingsFile().set("teleport.check-safe-destination", false);
        homes.settingsFile().save();
        homes.reload();
        PlayerMock p = join("Worlds");

        p.teleport(new Location(nether, 0, 64, 0));
        p.performCommand("sethome n1");
        assertTrue(drain(p).contains("n1"));
        p.performCommand("sethome n2");
        assertTrue(drain(p).contains("only have 1 home(s) in world_nether"));
        // Overwriting the one nether home in the nether is allowed (it does not count against itself).
        p.performCommand("sethome n1");
        assertFalse(drain(p).contains("only have"));

        // Moving an overworld home into the nether is blocked by the same limit.
        p.teleport(ground(5, 5));
        p.performCommand("sethome main");
        drain(p);
        p.teleport(new Location(nether, 3, 64, 3));
        assertEquals(HomeResult.WORLD_LIMIT_REACHED,
                homes.homes().relocate(p.getUniqueId(), "main", p.getLocation(), p));
        assertEquals(HomeResult.MOVED, homes.homes().relocate(p.getUniqueId(), "main", p.getLocation(), null),
                "admin moves ignore world limits");
        p.addAttachment(homes, "nexushomes.bypass.world-limits", true);
        p.performCommand("sethome n3");
        assertFalse(drain(p).contains("only have"));
        assertEquals(3, homes.homes().homes(p.getUniqueId()).size());

        // Blocked-from world: /home is refused while standing in the arena.
        p.teleport(new Location(arena, 0, 64, 0));
        p.performCommand("home n1");
        assertTrue(drain(p).contains("can't teleport home from arena"));
        assertEquals(arena, p.getWorld());
        p.addAttachment(homes, "nexushomes.bypass.blocked-worlds", true);
        p.performCommand("home n1");
        settle();
        assertEquals(nether, p.getWorld());
    }

    @Test
    void importsEssentialsHomes() throws Exception {
        java.io.File userdata = new java.io.File(homes.getDataFolder().getParentFile(), "Essentials/userdata");
        userdata.mkdirs();
        PlayerMock online = join("Online");
        homes.homes().set(online.getUniqueId(), "base", ground(1, 1), null);
        UUID offline = UUID.randomUUID();
        java.nio.file.Files.writeString(new java.io.File(userdata, online.getUniqueId() + ".yml").toPath(), """
                last-account-name: Online
                homes:
                  base:
                    world: %s
                    world-name: world
                    x: 100.5
                    y: 70.0
                    z: -20.5
                    yaw: 90.0
                    pitch: 0.0
                  farm:
                    world: %s
                    x: 5.0
                    y: 64.0
                    z: 5.0
                    yaw: 0.0
                    pitch: 0.0
                  "bad name!":
                    world-name: world
                    x: 1
                    y: 1
                    z: 1
                """.formatted(world.getUID(), world.getUID()));
        java.nio.file.Files.writeString(new java.io.File(userdata, offline + ".yml").toPath(), """
                last-account-name: Gone
                homes:
                  mine:
                    world: world
                    x: 7.0
                    y: 30.0
                    z: 7.0
                """);
        java.nio.file.Files.writeString(new java.io.File(userdata, "not-a-uuid.yml").toPath(), "homes: {}");
        PlayerMock op = join("Op");
        op.setOp(true);
        op.performCommand("homes import essentials");
        for (int i = 0; i < 50 && !drainInto(op).contains("Imported"); i++) {
            Thread.sleep(50);
            server.getScheduler().performTicks(1);
        }
        assertTrue(lastImport.contains("Imported 2 homes of 2 players"), lastImport);
        assertTrue(lastImport.contains("Skipped 1 that already exist and 1 with an invalid"), lastImport);
        settle();
        // The existing "base" home was kept; "farm" (world given only as a UUID) was added and is live in the cache.
        assertEquals(1.0, homes.homes().home(online.getUniqueId(), "base").orElseThrow().location().x(), 0.6);
        Home farm = homes.homes().home(online.getUniqueId(), "farm").orElseThrow();
        assertEquals("world", farm.location().world());
        var loading = homes.homes().load(offline);
        for (int i = 0; i < 50 && !loading.isDone(); i++) {
            Thread.sleep(20);
            server.getScheduler().performTicks(1);
        }
        Home mine = loading.get().get("mine");
        assertEquals(30.0, mine.location().y(), 0.01);

        // overwrite replaces the existing home.
        op.performCommand("homes import essentials overwrite");
        lastImport = "";
        for (int i = 0; i < 50 && !drainInto(op).contains("Imported"); i++) {
            Thread.sleep(50);
            server.getScheduler().performTicks(1);
        }
        settle();
        assertTrue(lastImport.contains("Imported 3 homes"), lastImport);
        assertEquals(100.5, homes.homes().home(online.getUniqueId(), "base").orElseThrow().location().x(), 0.01);
    }

    private String lastImport = "";

    private String drainInto(PlayerMock p) {
        lastImport += drain(p);
        return lastImport;
    }
}
