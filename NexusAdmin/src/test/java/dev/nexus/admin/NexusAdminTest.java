package dev.nexus.admin;

import dev.nexus.admin.menu.AdminPanel;
import dev.nexus.admin.menu.DatabaseMenu;
import dev.nexus.admin.menu.InventoryView;
import dev.nexus.admin.menu.LogMenu;
import dev.nexus.admin.menu.PlayersMenu;
import dev.nexus.admin.menu.PluginsMenu;
import dev.nexus.core.NexusCore;
import dev.nexus.core.audit.AuditEntry;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.bukkit.permissions.PermissionAttachment;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.io.File;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusAdminTest {

    private ServerMock server;
    private NexusCore core;
    private NexusAdmin plugin;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        plugin = MockBukkit.load(NexusAdmin.class);
        settle();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        for (int i = 0; i < 4; i++) {
            org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(1);
            Thread.sleep(20);
        }
    }

    private PlayerMock admin(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        p.setOp(true);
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

    private static Menu menu(PlayerMock p) {
        var top = p.getOpenInventory().getTopInventory();
        return top != null && top.getHolder() instanceof Menu m ? m : null;
    }

    private static int slotOf(Menu menu, String nameContains) {
        for (int i = 0; i < menu.size(); i++) {
            ItemStack item = menu.getInventory().getItem(i);
            if (item != null && item.hasItemMeta() && item.getItemMeta().hasDisplayName()
                    && TextFormatter.plain(item.getItemMeta().displayName()).contains(nameContains)) {
                return i;
            }
        }
        return -1;
    }

    private static String lore(Menu menu, int slot) {
        ItemStack item = menu.getInventory().getItem(slot);
        StringBuilder sb = new StringBuilder();
        if (item != null && item.lore() != null) {
            item.lore().forEach(l -> sb.append(TextFormatter.plain(l)).append('\n'));
        }
        return sb.toString();
    }

    private List<AuditEntry> audit() throws Exception {
        settle();
        List<AuditEntry> list = core.audit().recent(50, null).get(5, TimeUnit.SECONDS);
        return list;
    }

    @Test
    void dashboardOpensWithStatisticsAndMissingPluginsAreMarked() throws Exception {
        PlayerMock a = admin("Admin");
        plugin.stats().refresh();
        settle();
        a.performCommand("nexus admin");
        Menu m = menu(a);
        assertInstanceOf(AdminPanel.class, m);
        assertEquals("dashboard", ((AdminPanel) m).id());
        int players = slotOf(m, "Players");
        assertTrue(players >= 0);
        assertTrue(lore(m, players).contains("Online: 1/"), lore(m, players));
        int db = slotOf(m, "Database");
        String dbLore = lore(m, db);
        assertTrue(dbLore.contains("SQLITE"), dbLore);
        assertFalse(dbLore.contains("Response time: - ms"), "the database was measured: " + dbLore);
        // NexusCrates is not installed in this test: its button is replaced and does nothing
        int crates = slotOf(m, "NexusCrates");
        assertTrue(crates >= 0);
        assertTrue(lore(m, crates).contains("Not installed"));
        m.performClick(a, crates);
        assertEquals("dashboard", ((AdminPanel) menu(a)).id());
        // and the section can't be opened by command either
        a.performCommand("nexus admin crates");
        assertTrue(drain(a).contains("NexusCrates is not installed"));
        assertEquals("1", core.placeholders().resolve(a, "admin_online"));
        assertEquals("SQLITE", core.placeholders().resolve(a, "admin_db_type"));
        assertNull(core.placeholders().resolve(a, "admin_nonsense"));
    }

    @Test
    void permissionsHideButtonsAndProtectTheDashboard() throws Exception {
        PlayerMock p = server.addPlayer("Helper");
        settle();
        p.performCommand("nadmin");
        assertNull(menu(p), "no permission");
        PermissionAttachment perms = p.addAttachment(plugin);
        perms.setPermission("nexusadmin.use", true);
        perms.setPermission("nexusadmin.log", true);
        p.performCommand("nadmin");
        Menu m = menu(p);
        assertNotNull(m);
        assertTrue(slotOf(m, "Players") < 0, "players need nexusadmin.players");
        assertTrue(slotOf(m, "Reload everything") < 0);
        assertTrue(slotOf(m, "Admin log") >= 0);
        p.performCommand("nadmin player Helper");
        assertTrue(drain(p).toLowerCase().contains("permission"));
    }

    @Test
    void playerPageShowsStatisticsAndActionsAreLogged() throws Exception {
        PlayerMock a = admin("Admin");
        PlayerMock t = server.addPlayer("Target");
        settle();
        t.teleport(new Location(server.getWorld("world"), 100, 70, 100));
        t.setHealth(5);
        a.performCommand("nexus admin player Target");
        Menu m = menu(a);
        assertEquals("player", ((AdminPanel) m).id());
        int head = slotOf(m, "Target");
        String stats = lore(m, head);
        assertTrue(stats.contains("Playtime:"), stats);
        assertTrue(stats.contains("Balance:"), stats);
        assertTrue(stats.contains("Origin: -"), "NexusOrigins missing shows -: " + stats);
        assertTrue(slotOf(m, "NexusEconomy") >= 0, "economy button needs NexusEconomy");

        m.performClick(a, slotOf(m, "Teleport to"));
        settle();
        assertEquals(100, a.getLocation().getBlockX());
        m.performClick(a, slotOf(m, "Heal and feed"));
        assertEquals(20.0, t.getHealth());

        m.performClick(a, slotOf(m, "Kick"));
        assertTrue(core.chatInput().submit(a, "Spamming chat"));
        settle();
        Menu confirm = menu(a);
        assertInstanceOf(ConfirmMenu.class, confirm);
        ((ConfirmMenu) confirm).confirm(a);
        settle();
        assertFalse(t.isOnline());

        List<AuditEntry> log = audit();
        assertTrue(log.stream().anyMatch(e -> e.action().equals("admin.teleport") && e.target().equals("Target")));
        assertTrue(log.stream().anyMatch(e -> e.action().equals("admin.heal")));
        assertTrue(log.stream().anyMatch(e -> e.action().equals("admin.kick") && e.details().equals("Spamming chat")));
    }

    @Test
    void offlinePlayersAreFoundFromThePlayerRecords() throws Exception {
        PlayerMock a = admin("Admin");
        PlayerMock gone = server.addPlayer("Gone");
        settle();
        gone.disconnect();
        settle();
        a.performCommand("nadmin player Gone");
        for (int i = 0; i < 5 && !(menu(a) instanceof AdminPanel); i++) {
            settle();
        }
        AdminPanel page = (AdminPanel) menu(a);
        assertEquals("Gone", page.target().getName());
        page.performClick(a, slotOf(page, "Teleport to"));
        assertTrue(drain(a).contains("Gone is not online"));
        a.performCommand("nadmin player Nobody");
        for (int i = 0; i < 5; i++) {
            settle();
        }
        assertTrue(drain(a).contains("No player named Nobody"));
    }

    @Test
    void inventoryIsACopyWithoutTheEditPermission() throws Exception {
        PlayerMock mod = server.addPlayer("Mod");
        PermissionAttachment perms = mod.addAttachment(plugin);
        perms.setPermission("nexusadmin.use", true);
        perms.setPermission("nexusadmin.players", true);
        perms.setPermission("nexusadmin.player.inventory", true);
        PlayerMock t = server.addPlayer("Target");
        settle();
        t.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 5));
        t.getInventory().setHelmet(new ItemStack(Material.IRON_HELMET));
        mod.performCommand("nadmin player Target");
        Menu page = menu(mod);
        page.performClick(mod, slotOf(page, "Inventory"));
        Menu view = menu(mod);
        assertInstanceOf(InventoryView.class, view);
        assertEquals(Material.DIAMOND, view.getInventory().getItem(27).getType(), "hotbar is the 4th row");
        assertEquals(Material.IRON_HELMET, view.getInventory().getItem(36).getType());
        assertFalse(view.performClick(mod, 27) && t.getInventory().getItem(0) == null);
        assertEquals(5, t.getInventory().getItem(0).getAmount(), "a copy: nothing is taken");

        perms.setPermission("nexusadmin.player.inventory.edit", true);
        mod.performCommand("nadmin player Target");
        page = menu(mod);
        page.performClick(mod, slotOf(page, "Inventory"));
        assertEquals(t.getInventory(), mod.getOpenInventory().getTopInventory(), "the live inventory");
        List<AuditEntry> log = audit();
        assertTrue(log.stream().anyMatch(e -> e.action().equals("admin.inventory.view")));
        assertTrue(log.stream().anyMatch(e -> e.action().equals("admin.inventory.edit")));
    }

    @Test
    void commandButtonsOnlyAcceptOneSafeWordPerAnswer() {
        assertEquals("eco give Steve 100", AdminActions.fill("eco give {1} {2}", null, List.of("Steve", "100")));
        assertEquals("rewards reset Alex", AdminActions.fill("/rewards reset {target}", "Alex", List.of()));
        assertNull(AdminActions.fill("eco give {1} {2}", null, List.of("Steve", "100;op")));
        assertNull(AdminActions.fill("eco give {1} {2}", null, List.of("Steve", "1 2")));
        assertNull(AdminActions.fill("eco give {1}", null, List.of("<red>x")));
    }

    @Test
    void runButtonsAskConfirmAndRunAsTheAdmin() throws Exception {
        PlayerMock a = admin("Admin");
        a.performCommand("nexus admin player Admin");
        AdminPanel page = (AdminPanel) menu(a);
        // 'Reset daily rewards' needs NexusRewards: not installed, so not clickable; use a section that exists
        assertTrue(slotOf(page, "NexusRewards") >= 0);
        a.closeInventory();
        // A run: button through the generic path, with a prompt and confirmation
        AdminActions.run(plugin, page, a, "nexus info {1}", List.of("player"), true);
        assertTrue(core.chatInput().submit(a, "extra"));
        settle();
        assertInstanceOf(ConfirmMenu.class, menu(a));
        ((ConfirmMenu) menu(a)).confirm(a);
        settle();
        assertTrue(audit().stream().anyMatch(e -> e.action().equals("admin.command") && e.details().equals("/nexus info extra")));
    }

    @Test
    void pluginsIntegrationsDatabaseAndLogMenus() throws Exception {
        PlayerMock a = admin("Admin");
        core.audit().record(a, plugin, "eco.give", "Steve", "100").join();
        core.audit().record(a, plugin, "warp.delete", "spawn", "").join();
        settle();
        a.performCommand("nexus admin");
        Menu dash = menu(a);

        dash.performClick(a, slotOf(dash, "Plugins"));
        Menu plugins = menu(a);
        assertInstanceOf(PluginsMenu.class, plugins);
        assertTrue(slotOf(plugins, "NexusCore") >= 0);
        int self = slotOf(plugins, "NexusAdmin");
        assertTrue(lore(plugins, self).contains("running"));
        plugins.performClick(a, self);
        ((ConfirmMenu) menu(a)).confirm(a);
        assertTrue(drain(a).contains("Reloaded NexusAdmin"));
        assertTrue(audit().stream().anyMatch(e -> e.action().equals("admin.reload") && e.target().equals("NexusAdmin")));

        a.performCommand("nexus admin");
        dash = menu(a);
        dash.performClick(a, slotOf(dash, "Integrations"));
        Menu integrations = menu(a);
        assertTrue(slotOf(integrations, "Vault") >= 0);

        a.performCommand("nexus admin");
        dash = menu(a);
        dash.performClick(a, slotOf(dash, "Database"));
        DatabaseMenu db = (DatabaseMenu) menu(a);
        settle();
        assertTrue(db.schemaVersions().containsKey("core"), db.schemaVersions().toString());
        assertTrue(slotOf(db, "core") >= 0);

        a.performCommand("nexus admin");
        dash = menu(a);
        dash.performClick(a, slotOf(dash, "Admin log"));
        LogMenu log = (LogMenu) menu(a);
        long until = System.currentTimeMillis() + 10_000;
        while (!log.loaded() && System.currentTimeMillis() < until) {
            settle();
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        assertTrue(log.loaded(), "the log finished loading");
        // the menu draws the rows in a task scheduled when the list arrives, so give that task its tick
        settle();
        assertTrue(slotOf(log, "eco.give") >= 0);
        assertTrue(slotOf(log, "warp.delete") >= 0);
        LogMenu eco = new LogMenu(plugin, "eco", true);
        for (int i = 0; i < 5 && !eco.loaded(); i++) {
            settle();
        }
        eco.open(a);
        assertTrue(slotOf(eco, "eco.give") >= 0);
        assertTrue(slotOf(eco, "warp.delete") < 0, "filtered by action");
    }

    @Test
    void sectionsAddedByOtherPluginsAppearAndOpen() throws Exception {
        PlayerMock a = admin("Admin");
        java.util.concurrent.atomic.AtomicInteger opened = new java.util.concurrent.atomic.AtomicInteger();
        core.adminSections().register(new dev.nexus.core.admin.AdminSection("test-extra", "TestPlugin", "Test extra",
                "A test section", Material.DIAMOND, null, p -> opened.incrementAndGet()));
        core.adminSections().register(new dev.nexus.core.admin.AdminSection("test-hidden", "TestPlugin", "Hidden one",
                "needs a permission", Material.EMERALD, "test.never", p -> opened.addAndGet(100)));
        a.addAttachment(plugin, "test.never", false);
        a.performCommand("nexus admin");
        Menu dash = menu(a);
        dash.performClick(a, slotOf(dash, "Extensions"));
        Menu sections = menu(a);
        assertInstanceOf(dev.nexus.admin.menu.SectionsMenu.class, sections);
        assertTrue(slotOf(sections, "Test extra") >= 0);
        assertTrue(slotOf(sections, "Hidden one") < 0, "sections the admin has no permission for are hidden");
        sections.performClick(a, slotOf(sections, "Test extra"));
        assertEquals(1, opened.get());
    }

    @Test
    void playerListAndDebugTools() throws Exception {
        PlayerMock a = admin("Admin");
        server.addPlayer("Zed");
        settle();
        a.performCommand("nexus admin players");
        PlayersMenu list = (PlayersMenu) menu(a);
        int zed = slotOf(list, "Zed");
        assertTrue(zed >= 0);
        list.performClick(a, zed);
        assertEquals("Zed", ((AdminPanel) menu(a)).target().getName());

        a.performCommand("nexus admin debug");
        AdminPanel debug = (AdminPanel) menu(a);
        assertEquals("debug", debug.id());
        boolean before = core.logger().isDebug();
        debug.performClick(a, slotOf(debug, "Debug logging"));
        assertEquals(!before, core.logger().isDebug());
        var pending = DebugReport.write(plugin, a);
        for (int i = 0; i < 20 && !pending.isDone(); i++) {
            settle();
        }
        File report = pending.get(5, TimeUnit.SECONDS);
        String text = Files.readString(report.toPath());
        assertTrue(text.contains("NexusAdmin"));
        assertTrue(text.contains("== Integrations"));
        settle();
        assertTrue(drain(a).contains("Debug report written"));
        assertTrue(audit().stream().anyMatch(e -> e.action().equals("admin.debug")));
        assertTrue(audit().stream().anyMatch(e -> e.action().equals("admin.debug-report")));
    }

    @Test
    void sectionsUseTheInstalledPluginsStatisticsAndCommands() throws Exception {
        var warps = MockBukkit.load(dev.nexus.warps.NexusWarps.class);
        PlayerMock a = admin("Admin");
        warps.warps().create(a, "market", a.getLocation(), true);
        warps.warps().create(a, "farm", a.getLocation(), false);
        settle();
        plugin.stats().hookSources();
        plugin.stats().refresh();
        assertEquals("2", core.placeholders().resolve(a, "admin_warps"));
        assertEquals("1", core.placeholders().resolve(a, "admin_server_warps"));
        a.performCommand("nexus admin");
        Menu dash = menu(a);
        int tile = slotOf(dash, "Warps");
        assertTrue(lore(dash, tile).contains("Warps: 2"), lore(dash, tile));
        dash.performClick(a, tile);
        AdminPanel section = (AdminPanel) menu(a);
        assertEquals("warps", section.id());
        assertTrue(section.hasParent());
        section.performClick(a, slotOf(section, "Delete a warp"));
        assertTrue(core.chatInput().submit(a, "farm"));
        settle();
        ((ConfirmMenu) menu(a)).confirm(a);
        settle();
        assertTrue(warps.warps().get("farm").isEmpty(), "deleted through /warps delete, as the admin");
        assertTrue(warps.warps().get("market").isPresent());
        assertTrue(audit().stream().anyMatch(e -> e.action().equals("admin.command") && e.details().equals("/warps delete farm")));
    }
}
