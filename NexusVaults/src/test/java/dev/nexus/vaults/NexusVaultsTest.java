package dev.nexus.vaults;

import dev.nexus.core.NexusCore;
import dev.nexus.guilds.GuildResult;
import dev.nexus.guilds.GuildRank;
import dev.nexus.guilds.NexusGuilds;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.*;

class NexusVaultsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusGuilds guilds;
    private NexusVaults plugin;
    private TestEconomy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        guilds = MockBukkit.load(NexusGuilds.class);
        plugin = MockBukkit.load(NexusVaults.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        // a server disables dependents before Core; do the same so open vaults can still be saved
        server.getPluginManager().disablePlugin(plugin);
        MockBukkit.unmock();
    }

    private void settle() {
        for (int i = 0; i < 4; i++) {
            assertTrue(core.database().awaitQueued(5000));
            server.getScheduler().performTicks(2);
        }
    }

    private void waitFor(java.util.function.BooleanSupplier done, String what) throws InterruptedException {
        for (int i = 0; i < 200 && !done.getAsBoolean(); i++) {
            server.getScheduler().performTicks(1);
            Thread.sleep(20);
        }
        assertTrue(done.getAsBoolean(), what);
    }

    private java.util.List<Integer> pages(String owner) {
        try {
            return plugin.service().store().pagesWithItems(owner);
        } catch (java.sql.SQLException e) {
            throw new AssertionError(e);
        }
    }

    private static Vault top(PlayerMock p) {
        Inventory top = p.getOpenInventory().getTopInventory();
        return top != null && top.getHolder(false) instanceof Vault v ? v : null;
    }

    private Inventory open(PlayerMock p, int page) {
        plugin.openOwn(p, page);
        settle();
        assertNotNull(top(p), "vault did not open");
        return p.getOpenInventory().getTopInventory();
    }

    private void close(PlayerMock p) {
        p.closeInventory();
        settle();
    }

    /** A click on a vault slot; returns whether it was allowed. */
    private boolean click(PlayerMock p, InventoryAction action, ItemStack cursor) {
        p.setItemOnCursor(cursor);
        var event = new InventoryClickEvent(p.getOpenInventory(), InventoryType.SlotType.CONTAINER, 0, ClickType.LEFT, action);
        server.getPluginManager().callEvent(event);
        return !event.isCancelled();
    }

    @Test
    void itemsStayInTheVaultAfterClosing() {
        PlayerMock p = server.addPlayer("Anna");
        open(p, 1).setItem(4, new ItemStack(Material.DIAMOND, 12));
        close(p);
        assertNull(plugin.service().session(p.getUniqueId().toString(), 1), "the closed vault is let go");
        assertEquals(new ItemStack(Material.DIAMOND, 12), open(p, 1).getItem(4));
    }

    @Test
    void closingInTheSameTickAsAClickSavesOnce() {
        PlayerMock p = server.addPlayer("Anna");
        open(p, 1).setItem(0, new ItemStack(Material.STONE));
        assertTrue(click(p, InventoryAction.PICKUP_ALL, new ItemStack(Material.AIR)));
        p.closeInventory();
        var errors = new java.util.ArrayList<String>();
        var handler = new java.util.logging.Handler() {
            public void publish(java.util.logging.LogRecord r) {
                if (r.getLevel() == java.util.logging.Level.SEVERE) {
                    errors.add(r.getMessage());
                }
            }
            public void flush() {
            }
            public void close() {
            }
        };
        plugin.getLogger().addHandler(handler);
        settle();
        assertEquals(java.util.List.of(), errors);
        assertEquals(new ItemStack(Material.STONE), open(p, 1).getItem(0));
    }

    @Test
    void shutdownSavesAnOpenVault() {
        PlayerMock p = server.addPlayer("Anna");
        open(p, 1).setItem(0, new ItemStack(Material.EMERALD, 3));
        server.getPluginManager().disablePlugin(plugin);
        server.getPluginManager().enablePlugin(plugin);
        settle();
        assertEquals(new ItemStack(Material.EMERALD, 3), open(p, 1).getItem(0));
    }

    @Test
    void onlyOneViewerAndOnePageOwner() {
        PlayerMock p = server.addPlayer("Anna");
        PlayerMock staff = server.addPlayer("Zed");
        staff.setOp(true);
        open(p, 1);
        plugin.service().open(staff, p.getUniqueId().toString(), 1, net.kyori.adventure.text.Component.text("x"), () -> true, () -> true);
        settle();
        assertNull(top(staff), "a second viewer is refused");
        close(p);

        // another server holds the page
        var lane = p.getUniqueId();
        assertNotNull(plugin.service().store().acquire(lane, lane.toString(), 1, "other", System.currentTimeMillis(),
                System.currentTimeMillis() + 60_000).join());
        plugin.openOwn(p, 1);
        settle();
        assertNull(top(p), "leased elsewhere");
    }

    @Test
    void blockedItemsAndMissingPagesAreRefused() {
        PlayerMock p = server.addPlayer("Anna");
        open(p, 1);
        assertFalse(click(p, InventoryAction.PLACE_ALL, new ItemStack(Material.BEDROCK)));
        assertTrue(click(p, InventoryAction.PLACE_ALL, new ItemStack(Material.STONE)));
        close(p);
        // page 2 is not owned: it can be looked at, but nothing goes in
        open(p, 2);
        assertFalse(click(p, InventoryAction.PLACE_ALL, new ItemStack(Material.STONE)));
    }

    @Test
    void aPageCanBeBoughtOnce() {
        PlayerMock p = server.addPlayer("Anna");
        economy.deposit(p, 8000);
        plugin.buy(p);
        plugin.buy(p); // the second click while the first is running does nothing
        settle();
        assertEquals(3000, economy.getBalance(p), 0.001);
        open(p, 2);
        assertTrue(click(p, InventoryAction.PLACE_ALL, new ItemStack(Material.STONE)));
    }

    private void guild(PlayerMock leader, PlayerMock member) throws Exception {
        var created = guilds.guilds().create(leader, "Knights", "KN");
        for (int i = 0; i < 100 && !created.isDone(); i++) {
            server.getScheduler().performTicks(1);
            Thread.sleep(20);
        }
        assertEquals(GuildResult.OK, created.getNow(null));
        guilds.guilds().invite(leader, member);
        guilds.guilds().accept(member, "Knights");
        settle();
        assertTrue(guilds.guilds().sameGuild(leader.getUniqueId(), member.getUniqueId()));
    }

    @Test
    void guildRanksDecideWhoTakesAndTheLogShowsIt() throws Exception {
        PlayerMock leader = server.addPlayer("Anna");
        PlayerMock member = server.addPlayer("Bob");
        guild(leader, member);
        member.performCommand("guild vault");
        settle();
        Vault vault = top(member);
        assertNotNull(vault);
        assertTrue(click(member, InventoryAction.PLACE_ALL, new ItemStack(Material.IRON_INGOT)));
        assertFalse(click(member, InventoryAction.PICKUP_ALL, new ItemStack(Material.AIR)));
        vault.getInventory().setItem(0, new ItemStack(Material.IRON_INGOT, 5));
        close(member);

        var moves = plugin.service().store().moves(vault.lane, vault.owner, 10).join();
        assertEquals(1, moves.size());
        assertEquals("Bob", moves.getFirst().player());
        assertEquals("PUT", moves.getFirst().action());
        assertEquals(5, moves.getFirst().amount());

        leader.performCommand("guild vault");
        settle();
        assertTrue(click(leader, InventoryAction.PICKUP_ALL, new ItemStack(Material.AIR)));
    }

    @Test
    void aDisbandedGuildsItemsGoToTheLeader() throws Exception {
        PlayerMock leader = server.addPlayer("Anna");
        PlayerMock member = server.addPlayer("Bob");
        guild(leader, member);
        member.performCommand("guild vault");
        settle();
        top(member).getInventory().setItem(2, new ItemStack(Material.GOLD_INGOT, 7));
        guilds.guilds().forceDisband(guilds.guilds().guildOf(leader.getUniqueId()).orElseThrow());
        assertNull(top(member), "closed for everyone");
        // the move runs off the main thread once the last write is stored
        String recovery = "r:" + leader.getUniqueId();
        waitFor(() -> !pages(recovery).isEmpty(), "the pages were not handed to the leader");
        plugin.openRecovery(leader);
        waitFor(() -> top(leader) != null, "the recovery page did not open");
        assertEquals(new ItemStack(Material.GOLD_INGOT, 7), leader.getOpenInventory().getTopInventory().getItem(2));
        assertFalse(click(leader, InventoryAction.PLACE_ALL, new ItemStack(Material.STONE)), "recovery only gives out");
        assertTrue(click(leader, InventoryAction.PICKUP_ALL, new ItemStack(Material.AIR)));
    }
}
