package dev.nexus.warps;

import dev.nexus.core.NexusCore;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.IconPickerMenu;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.warps.menu.WarpOptionsMenu;
import dev.nexus.warps.menu.WarpsMenu;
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
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusWarpsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusWarps plugin;
    private WorldMock world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        core.teleports().setExecutor((player, location) -> CompletableFuture.completedFuture(player.teleport(location)));
        plugin = MockBukkit.load(NexusWarps.class);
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

    private PlayerMock admin(String name) throws Exception {
        PlayerMock p = join(name);
        p.setOp(true);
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

    private static String drain(ConsoleCommandSenderMock console) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = console.nextComponentMessage()) != null) {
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

    private static List<String> lore(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().lore() == null ? List.of()
                : item.getItemMeta().lore().stream().map(TextFormatter::plain).toList();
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
        for (String cmd : List.of("warps", "warp", "setwarp", "delwarp", "w", "pwarps")) {
            assertNotNull(server.getCommandMap().getCommand(cmd), "/" + cmd);
        }
        assertTrue(core.modules().get("warps").isPresent());
        assertEquals("0", core.placeholders().resolve(null, "warps_total"));
    }

    @Test
    void serverAndPlayerWarpsWithTeleportAndVisits() throws Exception {
        PlayerMock op = admin("Op");
        op.setLocation(ground(100.5, 100.5));
        op.performCommand("setwarp spawn"); // auto -> server warp for admins
        assertTrue(drain(op).contains("Warp spawn created"));
        assertTrue(plugin.warps().get("spawn").orElseThrow().isServerWarp());

        PlayerMock p = join("Pat");
        p.setLocation(ground(-50.5, 7.5));
        p.performCommand("setwarp shop"); // player warp
        assertTrue(drain(p).contains("Warp shop created"));
        Warp shop = plugin.warps().get("shop").orElseThrow();
        assertFalse(shop.isServerWarp());
        assertEquals("Pat", shop.ownerName());
        p.performCommand("setwarp shop2");
        assertTrue(drain(p).contains("limit of 1"), "default player limit 1");

        p.setLocation(ground(0, 0));
        p.performCommand("warp spawn");
        server.getScheduler().performTicks(200);
        assertEquals(100, p.getLocation().getBlockX());
        assertTrue(drain(p).contains("Warped to spawn"));
        assertEquals(1, plugin.warps().get("spawn").orElseThrow().visits());
        p.performCommand("warp shop");
        assertTrue(drain(p).contains("Please wait"), "cooldown");

        // Own visits don't count.
        core.cooldowns().clearAll(p.getUniqueId());
        p.performCommand("warp shop");
        server.getScheduler().performTicks(200);
        assertEquals(-51, p.getLocation().getBlockX());
        assertEquals(0, plugin.warps().get("shop").orElseThrow().visits());
        settle();

        // Persisted: a fresh repository sees both warps, with the visit count.
        List<Warp> stored = new WarpRepository(core.database()).loadAll();
        assertEquals(List.of("spawn", "shop"), stored.stream().map(Warp::name).toList());
        assertEquals(1, stored.getFirst().visits());
        assertEquals("2", core.placeholders().resolve(null, "warps_total"));
        assertEquals("1", core.placeholders().resolve(p, "warps_owned"));
        assertEquals("1", core.placeholders().resolve(null, "warps_visits_spawn"));
    }

    @Test
    void privateWarpsAndPermissionsAreEnforced() throws Exception {
        PlayerMock owner = join("Owner");
        owner.setLocation(ground(1, 1));
        owner.performCommand("warps create base");
        owner.performCommand("warps private base");
        assertTrue(drain(owner).contains("now private"));

        PlayerMock other = join("Other");
        other.performCommand("warp base");
        assertTrue(drain(other).contains("No warp called base"));
        assertTrue(plugin.warps().visible(other, WarpFilter.ALL, WarpSort.NAME).isEmpty());
        other.performCommand("warps delete base");
        assertTrue(drain(other).contains("No warp called base"), "private warps stay hidden");
        // A public warp of someone else: visible but not editable.
        owner.performCommand("warps public base");
        other.performCommand("warps rename base mine");
        assertTrue(drain(other).contains("can't change"));
        owner.performCommand("warps private base");

        PlayerMock op = admin("Op");
        op.setLocation(ground(5, 5));
        op.performCommand("warps server vip");
        op.performCommand("warps setperm vip group.vip");
        assertTrue(drain(op).contains("set to group.vip"));
        other.performCommand("warp vip");
        assertTrue(drain(other).contains("No warp called vip"));
        other.addAttachment(plugin, "group.vip", true);
        assertTrue(plugin.warps().canUse(other, plugin.warps().get("vip").orElseThrow()));
        op.performCommand("warps setperm base x.y");
        assertTrue(drain(op).contains("Only server warps"));
        op.performCommand("warps setperm vip none");
        assertNull(plugin.warps().get("vip").orElseThrow().permission());

        // Admin sees private warps and can manage them.
        assertEquals(2, plugin.warps().visible(op, WarpFilter.ALL, WarpSort.NAME).size());
        op.performCommand("warps delete base");
        assertTrue(drain(op).contains("Warp base deleted"));
    }

    @Test
    void validationAndEditCommands() throws Exception {
        PlayerMock p = join("Ed");
        p.performCommand("warps create b@d");
        assertTrue(drain(p).contains("isn't allowed"));
        p.performCommand("warps server x");
        assertTrue(drain(p).contains("permission"));
        p.performCommand("warps create home1");
        drain(p);
        p.performCommand("warps desc home1 My cozy little base");
        assertTrue(drain(p).contains("Description of home1 updated"));
        assertEquals("My cozy little base", plugin.warps().get("home1").orElseThrow().description());
        p.performCommand("warps desc home1 " + "x".repeat(65));
        assertTrue(drain(p).contains("at most 64"));
        p.performCommand("warps desc home1 clear");
        assertEquals("", plugin.warps().get("home1").orElseThrow().description());
        p.performCommand("warps rename home1 Base");
        assertTrue(drain(p).contains("renamed to Base"));
        assertTrue(plugin.warps().get("base").isPresent());
        p.performCommand("warps info base");
        String info = drain(p);
        assertTrue(info.contains("Base") && info.contains("Owner: Ed") && info.contains("No description"), info);

        // A cost with an economy that has no money: creation fails and nothing is created.
        plugin.settingsFile().set("player-warps.create-cost", 100.0);
        plugin.settingsFile().set("player-warps.default-limit", 5);
        plugin.settingsFile().save();
        plugin.reload();
        core.economy().setProvider(new TestEconomy());
        p.performCommand("warps create paid");
        String out = drain(p);
        assertTrue(out.contains("costs"), out);
        assertTrue(plugin.warps().get("paid").isEmpty());
        // Without an economy there is nothing to charge with, so creating stays free.
        core.economy().setProvider(null);
        p.performCommand("warps create free");
        assertTrue(plugin.warps().get("free").isPresent());
    }

    @Test
    void consoleTabCompletionAndHelp() throws Exception {
        PlayerMock op = admin("Op");
        op.performCommand("warps server spawn");
        PlayerMock p = join("Tab");
        p.performCommand("warps create pond");
        ConsoleCommandSenderMock console = server.getConsoleSender();
        server.dispatchCommand(console, "warps");
        String list = drain(console);
        assertTrue(list.contains("All warps (2)") && list.contains("spawn") && list.contains("pond by Tab"), list);
        server.dispatchCommand(console, "warps list server");
        assertFalse(drain(console).contains("pond"));
        server.dispatchCommand(console, "warp spawn");
        assertTrue(drain(console).contains("Only players"));
        server.dispatchCommand(console, "delwarp pond");
        assertTrue(drain(console).contains("Warp pond deleted"), "console can manage");
        server.dispatchCommand(console, "warps help");
        assertTrue(drain(console).contains("NexusWarps - commands"));

        Command warp = server.getCommandMap().getCommand("warp");
        assertEquals(List.of("spawn"), warp.tabComplete(p, "warp", new String[]{"sp"}));
        Command warps = server.getCommandMap().getCommand("warps");
        List<String> subs = warps.tabComplete(p, "warps", new String[]{""});
        assertTrue(subs.containsAll(List.of("create", "delete", "list", "tp", "info")), subs.toString());
        assertFalse(subs.contains("server") || subs.contains("setperm") || subs.contains("reload"), subs.toString());
        assertEquals(List.of(), warps.tabComplete(p, "warps", new String[]{"delete", ""}), "can't manage spawn");
        assertEquals(List.of("all", "server", "player", "mine"), warps.tabComplete(p, "warps", new String[]{"list", ""}));
    }

    @Test
    void menuBrowseFilterSortAndTeleport() throws Exception {
        PlayerMock op = admin("Op");
        op.setLocation(ground(30, 30));
        op.performCommand("warps server arena");
        PlayerMock p = join("Gui");
        p.setLocation(ground(0, 0));
        p.performCommand("warps create farm");
        drain(p);
        p.performCommand("warps");
        assertInstanceOf(WarpsMenu.class, holder(p));
        int arena = slotNamed(p, "arena");
        int farm = slotNamed(p, "farm");
        assertTrue(arena >= 0 && farm >= 0);
        assertEquals(Material.NETHER_STAR, top(p).getItem(arena).getType());
        assertTrue(lore(top(p).getItem(arena)).contains("Click to teleport"));

        click(p, "Filter");
        assertEquals(WarpFilter.SERVER, ((WarpsMenu) holder(p)).filter());
        assertTrue(slotNamed(p, "farm") < 0 && slotNamed(p, "arena") >= 0);
        click(p, "Filter");
        click(p, "Filter");
        assertEquals(WarpFilter.MINE, ((WarpsMenu) holder(p)).filter());
        assertTrue(slotNamed(p, "arena") < 0 && slotNamed(p, "farm") >= 0);
        click(p, "Filter");
        click(p, "Sort");
        assertEquals(WarpSort.VISITS, ((WarpsMenu) holder(p)).sort());

        // Clicking a warp you can't manage teleports straight away.
        click(p, slotNamed(p, "arena"), ClickType.LEFT);
        server.getScheduler().performTicks(200);
        assertEquals(30, p.getLocation().getBlockX());
    }

    @Test
    void optionsMenuFlow() throws Exception {
        PlayerMock p = join("Opt");
        p.setLocation(ground(0, 0));
        p.performCommand("warps create farm");
        p.performCommand("warps");
        click(p, slotNamed(p, "farm"), ClickType.LEFT);
        assertInstanceOf(WarpOptionsMenu.class, holder(p));
        assertTrue(slotNamed(p, "Permission") < 0, "permission button hidden on player warps");

        click(p, "Visibility");
        assertFalse(plugin.warps().get("farm").orElseThrow().isPublic());
        assertTrue(name(top(p).getItem(slotNamed(p, "Visibility"))).contains("Private"));

        click(p, "Description");
        assertTrue(core.chatInput().submit(p, "Wheat and carrots"));
        server.getScheduler().performTicks(1);
        assertEquals("Wheat and carrots", plugin.warps().get("farm").orElseThrow().description());
        assertInstanceOf(WarpOptionsMenu.class, holder(p));

        click(p, "Rename");
        assertTrue(core.chatInput().submit(p, "fields"));
        server.getScheduler().performTicks(1);
        assertEquals("fields", ((WarpOptionsMenu) holder(p)).warpName());

        click(p, "Change icon");
        assertInstanceOf(IconPickerMenu.class, holder(p));
        click(p, "Compass");
        assertEquals(Material.COMPASS, plugin.warps().get("fields").orElseThrow().icon());
        assertEquals(Material.COMPASS, top(p).getItem(4).getType());

        p.setLocation(ground(40, 40));
        click(p, "Move here");
        assertInstanceOf(ConfirmMenu.class, holder(p));
        click(p, "Confirm");
        assertEquals(40, (int) plugin.warps().get("fields").orElseThrow().location().x());

        click(p, "Delete warp");
        click(p, "Confirm");
        assertInstanceOf(WarpsMenu.class, holder(p));
        assertTrue(plugin.warps().get("fields").isEmpty());
        assertTrue(slotNamed(p, "No warps here") >= 0);

        // Create through the menu button + chat prompt.
        click(p, "Create a warp here");
        assertTrue(core.chatInput().submit(p, "mine"));
        server.getScheduler().performTicks(1);
        assertTrue(plugin.warps().get("mine").isPresent());
        assertInstanceOf(WarpsMenu.class, holder(p));
    }

    @Test
    void serverWarpOptionsForAdmins() throws Exception {
        PlayerMock op = admin("Op");
        op.setLocation(ground(3, 3));
        op.performCommand("warps server hub");
        op.performCommand("warps edit hub");
        assertInstanceOf(WarpOptionsMenu.class, holder(op));
        assertTrue(slotNamed(op, "Visibility") < 0, "server warps have no visibility toggle");
        click(op, "Permission");
        assertTrue(core.chatInput().submit(op, "group.staff"));
        server.getScheduler().performTicks(1);
        assertEquals("group.staff", plugin.warps().get("hub").orElseThrow().permission());

        PlayerMock p = join("Plain");
        p.performCommand("warps edit hub");
        assertTrue(drain(p).contains("No warp called hub"), "restricted server warp stays hidden");
        assertFalse(holder(p) instanceof WarpOptionsMenu);
    }

    @Test
    void menuItemsCannotBeTaken() throws Exception {
        PlayerMock p = join("Thief");
        p.performCommand("warps create x");
        p.performCommand("warps");
        var event = p.simulateInventoryClick(p.getOpenInventory(), ClickType.SHIFT_LEFT, slotNamed(p, "x"));
        assertTrue(event.isCancelled());
        assertTrue(p.getInventory().isEmpty());
    }

    @Test
    void reloadReRegistersCommands() throws Exception {
        plugin.settingsFile().set("commands.warp.aliases", List.of("go"));
        plugin.settingsFile().save();
        PlayerMock op = admin("Op");
        op.performCommand("warps reload");
        assertTrue(drain(op).contains("reloaded"));
        assertNotNull(server.getCommandMap().getCommand("go"));
        assertTrue(core.modules().reload(core.modules().get("warps").orElseThrow()));
    }
}
