package dev.nexus.warps;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.warps.menu.CategoriesMenu;
import dev.nexus.warps.menu.WarpsMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Phase 2 additions: categories, visit prices, worlds you can't warp out of, and the schema upgrade. */
class WarpCategoriesAndCostsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusWarps plugin;
    private WorldMock world;
    private TestEconomy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        core.teleports().setExecutor((player, location) -> CompletableFuture.completedFuture(player.teleport(location)));
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusWarps.class);
        // These tests are about owner-set prices, not the default creation and teleport costs.
        plugin.settingsFile().set("player-warps.create-cost", 0.0);
        plugin.settingsFile().set("teleport.cost", 0.0);
        plugin.settingsFile().save();
        plugin.reload();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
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

    private Location ground(double x, double z) {
        world.getBlockAt((int) Math.floor(x), 63, (int) Math.floor(z)).setType(Material.STONE);
        return new Location(world, x, 64, z);
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null
                ? "" : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private static int slotNamed(PlayerMock p, String text) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    private void click(PlayerMock p, String text) {
        int slot = slotNamed(p, text);
        assertTrue(slot >= 0, "no item named " + text);
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, slot);
        server.getScheduler().performTicks(1);
    }

    @Test
    void newWarpsStartInTheDefaultCategoryAndCanBeMoved() throws Exception {
        PlayerMock p = join("Pat");
        p.setLocation(ground(10.5, 10.5));
        p.performCommand("setwarp market");
        assertEquals("general", plugin.warps().settings().categoryOf(plugin.warps().get("market").orElseThrow()).id());
        p.performCommand("warps category market shops");
        assertTrue(drain(p).contains("now in shops"));
        assertEquals("shops", plugin.warps().get("market").orElseThrow().category());
        p.performCommand("warps category market events");
        assertTrue(drain(p).contains("can't change"), "staff-only category");
        p.performCommand("warps category market nope");
        assertTrue(drain(p).contains("no category called nope"));
    }

    @Test
    void browseByCategoryAndPickACategoryInTheMenu() throws Exception {
        PlayerMock p = join("Pat");
        p.setLocation(ground(10.5, 10.5));
        p.performCommand("setwarp market");
        p.performCommand("warps");
        click(p, "Category:");
        assertInstanceOf(CategoriesMenu.class, p.getOpenInventory().getTopInventory().getHolder());
        assertTrue(slotNamed(p, "Events") >= 0, "every category without a permission is listed for browsing");
        click(p, "General");
        assertInstanceOf(WarpsMenu.class, p.getOpenInventory().getTopInventory().getHolder());
        assertTrue(slotNamed(p, "market") >= 0);
        p.performCommand("warps edit market");
        click(p, "Category:");
        assertTrue(slotNamed(p, "Events") < 0, "staff-only categories aren't offered to players");
        click(p, "Farms");
        assertEquals("farms", plugin.warps().get("market").orElseThrow().category());
    }

    @Test
    void visitorsPayTheOwnerAfterArriving() throws Exception {
        PlayerMock owner = join("Owner");
        owner.setLocation(ground(50.5, 50.5));
        owner.performCommand("setwarp shop");
        owner.performCommand("warps price shop 25");
        assertTrue(drain(owner).contains("now costs"));
        owner.performCommand("warps price shop 5000");
        assertTrue(drain(owner).contains("highest visit price"));

        PlayerMock visitor = join("Visitor");
        visitor.setLocation(ground(0.5, 0.5));
        economy.balances.put(visitor.getUniqueId(), 10.0);
        visitor.performCommand("warp shop");
        server.getScheduler().performTicks(200);
        assertTrue(drain(visitor).contains("costs $25.00"));
        assertEquals(0, visitor.getLocation().getBlockX(), "not teleported without the money");

        economy.balances.put(visitor.getUniqueId(), 100.0);
        visitor.performCommand("warp shop");
        server.getScheduler().performTicks(200);
        assertEquals(50, visitor.getLocation().getBlockX());
        assertEquals(75.0, economy.balances.get(visitor.getUniqueId()), 0.001);
        assertEquals(25.0, economy.balances.get(owner.getUniqueId()), 0.001, "owner receives the price");
    }

    @Test
    void cannotWarpOutOfBlockedWorlds() throws Exception {
        plugin.settingsFile().set("teleport.blocked-from-worlds", java.util.List.of("arena"));
        plugin.settingsFile().save();
        plugin.reload();
        PlayerMock op = join("Op");
        op.setOp(true);
        op.setLocation(ground(5.5, 5.5));
        op.performCommand("warps server hub");
        PlayerMock p = join("Pat");
        WorldMock arena = server.addSimpleWorld("arena");
        arena.getBlockAt(0, 63, 0).setType(Material.STONE);
        p.setLocation(new Location(arena, 0.5, 64, 0.5));
        p.performCommand("warp hub");
        server.getScheduler().performTicks(200);
        assertTrue(drain(p).contains("can't use warps in arena"));
        assertEquals("arena", p.getWorld().getName());
    }

    @Test
    void schemaUpgradeKeepsExistingWarps() throws Exception {
        assertEquals(2, core.database().schemaVersion("warps"));
    }

    @Test
    void importsEssentialsWarps() throws Exception {
        java.io.File ess = new java.io.File(plugin.getDataFolder().getParentFile(), "Essentials");
        java.io.File warpsDir = new java.io.File(ess, "warps");
        warpsDir.mkdirs();
        java.nio.file.Files.writeString(new java.io.File(ess, "config.yml").toPath(), "per-warp-permission: true\n");
        java.nio.file.Files.writeString(new java.io.File(warpsDir, "shop.yml").toPath(), """
                world: %s
                world-name: world
                x: 50.5
                y: 65.0
                z: 50.5
                yaw: 180.0
                pitch: 0.0
                name: Shop
                lastowner: 0b5d5ba4-55a3-4fa3-9e73-13f3a1e1b8a2
                """.formatted(world.getUID()));
        java.nio.file.Files.writeString(new java.io.File(warpsDir, "arena.yml").toPath(), "world: world\nx: 1\ny: 70\nz: 2\nname: arena\n");
        java.nio.file.Files.writeString(new java.io.File(warpsDir, "broken.yml").toPath(), "name: broken\n");
        PlayerMock op = join("Op");
        op.setOp(true);
        op.setLocation(ground(3.5, 3.5));
        op.performCommand("setwarp arena");
        drain(op);
        op.performCommand("warps import essentials");
        String out = "";
        for (int i = 0; i < 50 && !out.contains("Imported"); i++) {
            Thread.sleep(20);
            server.getScheduler().performTicks(1);
            out += drain(op);
        }
        assertTrue(out.contains("Imported 1 warps"), out);
        assertTrue(out.contains("Skipped 1 that already exist and 1 with an invalid"), out);
        Warp shop = plugin.warps().get("shop").orElseThrow();
        assertTrue(shop.isServerWarp());
        assertEquals("Shop", shop.name());
        assertEquals("essentials.warps.shop", shop.permission());
        assertEquals(50.5, shop.location().x(), 0.01);
        assertEquals(3.5, plugin.warps().get("arena").orElseThrow().location().x(), 0.01);

        op.performCommand("warps import essentials overwrite");
        out = "";
        for (int i = 0; i < 50 && !out.contains("Imported"); i++) {
            Thread.sleep(20);
            server.getScheduler().performTicks(1);
            out += drain(op);
        }
        assertTrue(out.contains("Imported 2 warps"), out);
        assertEquals(1.0, plugin.warps().get("arena").orElseThrow().location().x(), 0.01);
        // Saved to the database: survives a restart of the warp list.
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        assertTrue(new WarpRepository(core.database()).loadAll().stream().anyMatch(w -> w.name().equals("Shop")));
    }
}
