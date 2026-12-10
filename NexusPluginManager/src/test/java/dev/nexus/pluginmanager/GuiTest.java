package dev.nexus.pluginmanager;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuItem;
import dev.nexus.pluginmanager.config.BackupInfo;
import dev.nexus.pluginmanager.config.ConfigScanner;
import dev.nexus.pluginmanager.gui.*;
import dev.nexus.pluginmanager.integration.Check;
import dev.nexus.pluginmanager.integration.IntegrationStatus;
import dev.nexus.pluginmanager.integration.KnownPlugin;
import dev.nexus.pluginmanager.integration.SupportLevel;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;

class GuiTest {

    private ServerMock server;
    private NexusPluginManager plugin;
    private PmGui gui;
    private PlayerMock admin;
    private Plugin shop;
    private Path shopFolder;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusPluginManager.class);
        gui = plugin.gui();
        admin = server.addPlayer("Admin");
        admin.setOp(true);
        shop = MockBukkit.createMockPlugin("Shop");
        shopFolder = shop.getDataFolder().toPath();
        Files.createDirectories(shopFolder);
        Files.writeString(shopFolder.resolve("config.yml"), "price: 5\ndatabase-password: hunter2\n", StandardCharsets.UTF_8);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    // ---- helpers

    private static String text(ItemStack stack) {
        if (stack == null || !stack.hasItemMeta()) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        var meta = stack.getItemMeta();
        if (meta.displayName() != null) {
            sb.append(TextFormatter.plain(meta.displayName()));
        }
        if (meta.lore() != null) {
            meta.lore().forEach(l -> sb.append('\n').append(TextFormatter.plain(l)));
        }
        return sb.toString();
    }

    private static String allText(Menu menu) {
        return menu.items().values().stream().map(i -> text(i.item())).collect(Collectors.joining("\n"));
    }

    /** Slot of the first item whose text contains the fragment, or -1. */
    private static int slotOf(Menu menu, String fragment) {
        for (Map.Entry<Integer, MenuItem> e : menu.items().entrySet()) {
            if (text(e.getValue().item()).contains(fragment)) {
                return e.getKey();
            }
        }
        return -1;
    }

    private static boolean clickable(Menu menu, String fragment) {
        int slot = slotOf(menu, fragment);
        return slot >= 0 && menu.items().get(slot).action() != null;
    }

    private void settle() throws Exception {
        for (int i = 0; i < 40; i++) {
            server.getScheduler().performTicks(1);
            server.getScheduler().waitAsyncTasksFinished();
            Thread.sleep(10);
        }
    }

    private Menu openMenu(org.bukkit.entity.Player p) {
        var inv = p.getOpenInventory().getTopInventory();
        return inv != null && inv.getHolder() instanceof Menu m ? m : null;
    }

    private GuiData dataOf(List<PluginInfo> plugins, List<DependencyIssue> issues, List<IntegrationStatus> statuses) {
        return new GuiData(new ServerSnapshot(plugins, List.of(), List.of(), Instant.now()), issues, statuses, List.of(), System.currentTimeMillis());
    }

    private static PluginInfo info(String name, boolean enabled, boolean nexus) {
        return new PluginInfo(name, "1.0", enabled, nexus, nexus ? "dev.nexus.x.Main" : "org.x.Main", "26.1", "desc", "", List.of("me"),
                List.of(), List.of(), List.of(), List.of(), List.of("cmd" + name), List.of("perm." + name), 0);
    }

    private GuiData realData() throws Exception {
        GuiData[] out = new GuiData[1];
        gui.loadData(true, d -> out[0] = d);
        settle();
        assertNotNull(out[0], "data was not delivered");
        return out[0];
    }

    // ---- tests

    @Test
    void mainMenuShowsEveryAreaToAnAdminAndNothingToAPlayerWithoutPermissions() throws Exception {
        GuiData data = realData();
        MainMenu full = new MainMenu(gui, data);
        full.open(admin);
        for (String area : List.of("Plugins", "Integrations", "Dependencies", "Errors", "Performance", "Configuration", "Backups", "Updates", "Reload this plugin")) {
            assertTrue(clickable(full, area), area + " should be clickable for an admin");
        }
        PlayerMock guest = server.addPlayer("Guest");
        guest.addAttachment(plugin, "pluginmanager.use", true);
        MainMenu limited = new MainMenu(gui, data);
        limited.open(guest);
        assertEquals(-1, slotOf(limited, "Integrations"), "an area without permission is not shown");
        assertEquals(-1, slotOf(limited, "Reload this plugin"));
        assertFalse(limited.items().values().stream().anyMatch(i -> i.action() != null && text(i.item()).contains("Backups")));
    }

    @Test
    void clickingAnAreaChecksThePermissionAgain() throws Exception {
        PlayerMock guest = server.addPlayer("Guest");
        var attachment = guest.addAttachment(plugin);
        attachment.setPermission("pluginmanager.use", true);
        attachment.setPermission("pluginmanager.plugins", true);
        MainMenu menu = new MainMenu(gui, realData());
        menu.open(guest);
        int slot = slotOf(menu, "Installed:");
        assertTrue(slot >= 0 && clickable(menu, "Installed:"));
        attachment.setPermission("pluginmanager.plugins", false);
        menu.performClick(guest, slot);
        settle();
        Menu now = openMenu(guest);
        assertFalse(now instanceof PluginsMenu, "the permission was removed after the menu was opened");
    }

    @Test
    void openingByIdNeedsThePermission() throws Exception {
        PlayerMock guest = server.addPlayer("Guest");
        assertFalse(gui.open(guest, "backups", null));
        assertFalse(gui.open(guest, "nonsense", null));
        assertTrue(gui.open(admin, "plugins", null));
        settle();
        assertInstanceOf(PluginsMenu.class, openMenu(admin));
    }

    @Test
    void pluginListPagesSearchesAndFilters() {
        List<PluginInfo> plugins = new ArrayList<>();
        for (int i = 0; i < 50; i++) {
            plugins.add(info("Plug" + String.format("%02d", i), i % 10 != 0, i % 5 == 0));
        }
        plugins.add(info("Unique", true, false));
        PluginsMenu menu = new PluginsMenu(gui, dataOf(plugins, List.of(), List.of()));
        menu.open(admin);
        assertEquals(51, menu.visible().size());
        assertEquals(3, menu.pageCount(), "21 per page");
        menu.nextPage();
        assertEquals(1, menu.page());
        menu.search("unique");
        assertEquals(List.of("Unique"), menu.visible().stream().map(PluginInfo::name).toList());
        assertEquals(0, menu.page());
        menu.search(null);
        menu.filter(PluginsMenu.Filter.DISABLED);
        assertEquals(5, menu.visible().size());
        menu.filter(PluginsMenu.Filter.NEXUS);
        assertEquals(10, menu.visible().size());
    }

    @Test
    void pluginsWithDependencyProblemsAreMarkedAndFilterable() {
        List<PluginInfo> plugins = List.of(info("Good", true, false), info("Bad", true, false));
        var issue = new DependencyIssue(DependencyIssue.Type.MISSING_REQUIRED, "Bad", "Missing", "Bad needs Missing, which is not installed");
        PluginsMenu menu = new PluginsMenu(gui, dataOf(plugins, List.of(issue), List.of()));
        menu.open(admin);
        String text = allText(menu);
        assertTrue(text.contains("Bad needs Missing"), text);
        menu.filter(PluginsMenu.Filter.PROBLEMS);
        assertEquals(List.of("Bad"), menu.visible().stream().map(PluginInfo::name).toList());
    }

    @Test
    void dependencyMenuListsProblemsAndTogglesNotes() {
        var problem = new DependencyIssue(DependencyIssue.Type.MISSING_REQUIRED, "A", "B", "A needs B");
        var note = new DependencyIssue(DependencyIssue.Type.SOFT_MISSING, "A", "C", "A can use C");
        GuiData data = dataOf(List.of(info("A", true, false)), List.of(problem, note), List.of());
        DependenciesMenu menu = new DependenciesMenu(gui, data, null);
        menu.open(admin);
        assertEquals(1, menu.visible().size());
        assertTrue(allText(menu).contains("A needs B") && !allText(menu).contains("A can use C"));
        menu.performClick(admin, slotOf(menu, "Showing"));
        assertEquals(2, menu.visible().size());
        assertEquals(2, new DependenciesMenu(gui, data, "A").visible().size(), "a plugin page shows its notes too");
    }

    @Test
    void integrationLevelsAreShownExactlyAsEvaluated() {
        KnownPlugin known = new KnownPlugin("Foo", List.of("Foo"), List.of(), true, "");
        List<IntegrationStatus> statuses = new ArrayList<>();
        for (SupportLevel level : SupportLevel.values()) {
            KnownPlugin k = new KnownPlugin("P" + level.name(), List.of("P" + level.name()), List.of(), true, "");
            statuses.add(new IntegrationStatus(k, level == SupportLevel.NOT_INSTALLED ? List.of() : List.of("P 1.0"), true, level,
                    level == SupportLevel.CONNECTED || level == SupportLevel.FULLY_TESTED ? List.of(new Check("a", true, "")) : List.of(),
                    true, level == SupportLevel.FULLY_TESTED ? "tested 1.0" : "", ""));
        }
        IntegrationsMenu menu = new IntegrationsMenu(gui, dataOf(List.of(), List.of(), statuses));
        menu.open(admin);
        for (var e : menu.items().entrySet()) {
            String t = text(e.getValue().item());
            if (t.contains("PNOT_INSTALLED")) {
                assertTrue(t.contains("not installed"), t);
            } else if (t.contains("PDETECTED")) {
                assertTrue(t.contains("Detected") && !t.contains("Fully") && !t.contains("Connected"), t);
            } else if (t.contains("PCONNECTED")) {
                assertTrue(t.contains("Connected") && !t.contains("Fully"), t);
            } else if (t.contains("PPARTIAL")) {
                assertTrue(t.contains("Partially supported"), t);
            } else if (t.contains("PFULLY_TESTED")) {
                assertTrue(t.contains("Fully tested"), t);
            }
        }
        assertEquals(PmGui.levelMaterial(SupportLevel.FULLY_TESTED), menu.items().values().stream()
                .filter(i -> text(i.item()).contains("PFULLY_TESTED")).findFirst().orElseThrow().item().getType());
    }

    @Test
    void integrationChecksShowPassAndFail() {
        KnownPlugin k = new KnownPlugin("Foo", List.of("Foo"), List.of(), true, "");
        var status = new IntegrationStatus(k, List.of("Foo 2"), true, SupportLevel.PARTIAL,
                List.of(new Check("balance", true, ""), new Check("withdraw", false, "returned an error")), true, "", "");
        IntegrationsMenu menu = new IntegrationsMenu(gui, dataOf(List.of(), List.of(), List.of(status)));
        menu.open(admin);
        menu.performClick(admin, slotOf(menu, "Foo"));
        LinesMenu lines = (LinesMenu) openMenu(admin);
        String t = allText(lines);
        assertTrue(t.contains("passed balance") && t.contains("failed withdraw") && t.contains("returned an error"), t);
    }

    @Test
    void errorMenuShowsGroupsClearsOnlyAfterConfirmationAndPermission() throws Exception {
        var monitor = plugin.errors();
        assertNotNull(monitor);
        monitor.collector().record("ERROR", "Shop", "[Shop] database exploded", new IllegalStateException("boom"));
        ErrorsMenu menu = new ErrorsMenu(gui, null);
        menu.open(admin);
        assertEquals(1, menu.visible().size());
        assertTrue(allText(menu).contains("Shop"), allText(menu));
        menu.performClick(admin, slotOf(menu, "Shop"));
        assertInstanceOf(LinesMenu.class, openMenu(admin));
        menu.open(admin);
        menu.performClick(admin, slotOf(menu, "Clear recorded errors"));
        ConfirmMenu confirm = assertInstanceOf(ConfirmMenu.class, openMenu(admin));
        assertEquals(1, monitor.collector().groups().size(), "nothing is cleared before confirming");
        confirm.confirm(admin);
        assertEquals(0, monitor.collector().groups().size());

        monitor.collector().record("ERROR", "Shop", "[Shop] again", new IllegalStateException("boom2"));
        PlayerMock mod = server.addPlayer("Mod");
        var att = mod.addAttachment(plugin);
        att.setPermission("pluginmanager.errors", true);
        ErrorsMenu limited = new ErrorsMenu(gui, null);
        limited.open(mod);
        assertEquals(-1, slotOf(limited, "Clear recorded errors"), "no clear button without the clear permission");
        att.setPermission("pluginmanager.errors.clear", true);
        limited.refresh();
        int slot = slotOf(limited, "Clear recorded errors");
        assertTrue(slot >= 0);
        att.setPermission("pluginmanager.errors.clear", false);
        limited.performClick(mod, slot);
        assertFalse(openMenu(mod) instanceof ConfirmMenu, "permission is checked again on click");
        assertEquals(1, monitor.collector().groups().size());
    }

    @Test
    void performanceMenuRendersWithoutInventingValues() {
        PerformanceMenu menu = new PerformanceMenu(gui);
        menu.open(admin);
        String t = allText(menu);
        assertTrue(t.contains("TPS") && t.contains("Memory") && t.contains("Uptime"), t);
        assertTrue(t.contains("Per-plugin cost is not measured here"), t);
    }

    @Test
    void configMenuListsFilesButNeverTheirContents() throws Exception {
        var result = ConfigScanner.scan(shopFolder, 100, 2048 * 1024L);
        ConfigFilesMenu menu = new ConfigFilesMenu(gui, "Shop", shopFolder, result);
        menu.open(admin);
        String t = allText(menu);
        assertTrue(t.contains("config.yml"), t);
        assertFalse(t.contains("hunter2") || t.contains("database-password"), "contents must not appear: " + t);
        ConfigPluginsMenu plugins = new ConfigPluginsMenu(gui, realData());
        assertTrue(plugins.names().contains("Shop"));
    }

    @Test
    void yamlCheckReportsBrokenFilesWithoutContent() throws Exception {
        Files.writeString(shopFolder.resolve("broken.yml"), "token: abc123secret\na: [oops\n");
        var result = ConfigScanner.scan(shopFolder, 100, 2048 * 1024L);
        ConfigFilesMenu menu = new ConfigFilesMenu(gui, "Shop", shopFolder, result);
        menu.open(admin);
        menu.performClick(admin, slotOf(menu, "Check YAML files"));
        settle();
        LinesMenu lines = assertInstanceOf(LinesMenu.class, openMenu(admin));
        String t = allText(lines);
        assertTrue(t.contains("broken.yml"), t);
        assertFalse(t.contains("abc123secret"), t);
    }

    @Test
    void backupFromTheGuiThenRestoreNeedsConfirmationAndRestoresTheFile() throws Exception {
        var result = ConfigScanner.scan(shopFolder, 100, 2048 * 1024L);
        ConfigFilesMenu files = new ConfigFilesMenu(gui, "Shop", shopFolder, result);
        files.open(admin);
        files.performClick(admin, slotOf(files, "Create a backup"));
        settle();
        List<BackupInfo> backups = plugin.backups().list("Shop");
        assertEquals(1, backups.size());
        Files.writeString(shopFolder.resolve("config.yml"), "price: 999\n");
        BackupMenu menu = new BackupMenu(gui, backups.get(0));
        menu.open(admin);
        menu.performClick(admin, slotOf(menu, "Restore"));
        settle();
        ConfirmMenu confirm = assertInstanceOf(ConfirmMenu.class, openMenu(admin));
        assertEquals("price: 999\n", Files.readString(shopFolder.resolve("config.yml")), "nothing written before confirming");
        confirm.confirm(admin);
        settle();
        assertTrue(Files.readString(shopFolder.resolve("config.yml")).contains("price: 5"));
        assertTrue(plugin.backups().list("Shop").size() >= 2, "the state before the restore was backed up");
    }

    @Test
    void restoreAndDeleteNeedTheirOwnPermissions() throws Exception {
        var info = plugin.backups().create("Shop", "1.0", shopFolder, "x");
        PlayerMock mod = server.addPlayer("Mod");
        var att = mod.addAttachment(plugin);
        att.setPermission("pluginmanager.backup", true);
        BackupMenu menu = new BackupMenu(gui, info);
        menu.open(mod);
        assertEquals(-1, slotOf(menu, "Restore"));
        assertEquals(-1, slotOf(menu, "Delete"));
        assertTrue(slotOf(menu, "Verify") >= 0);
        att.setPermission("pluginmanager.backup.delete", true);
        menu.refresh();
        int delete = slotOf(menu, "Delete");
        assertTrue(delete >= 0);
        att.setPermission("pluginmanager.backup.delete", false);
        menu.performClick(mod, delete);
        assertFalse(openMenu(mod) instanceof ConfirmMenu);
        assertTrue(plugin.backups().find(info.id()).isPresent());
        att.setPermission("pluginmanager.backup.delete", true);
        menu.performClick(mod, delete);
        ConfirmMenu confirm = assertInstanceOf(ConfirmMenu.class, openMenu(mod));
        assertTrue(plugin.backups().find(info.id()).isPresent(), "not deleted before confirming");
        confirm.confirm(mod);
        settle();
        assertTrue(plugin.backups().find(info.id()).isEmpty());
    }

    @Test
    void backupListShowsBackupsAndSearches() throws Exception {
        plugin.backups().create("Shop", "1.0", shopFolder, "first");
        BackupsMenu menu = new BackupsMenu(gui, plugin.backups().list(null), null);
        menu.open(admin);
        assertTrue(allText(menu).contains("Shop"));
        menu.search("nomatch");
        menu.refresh();
        assertFalse(allText(menu).contains("first"));
    }

    @Test
    void updatesMenuSaysOffByDefaultAndNeverChecksWhileOff() throws Exception {
        UpdatesMenu menu = new UpdatesMenu(gui);
        menu.open(admin);
        assertTrue(allText(menu).contains("Update checks are off"), allText(menu));
        menu.performClick(admin, slotOf(menu, "Check for updates"));
        settle();
        assertTrue(plugin.updates().all().isEmpty());
    }

    @Test
    void pluginPageShowsFactsAndLimitsShortcutsByPermission() throws Exception {
        GuiData data = dataOf(List.of(info("Foo", true, false)), List.of(), List.of());
        PluginInfoMenu menu = new PluginInfoMenu(gui, data, info("Foo", true, false));
        menu.open(admin);
        String t = allText(menu);
        assertTrue(t.contains("Foo") && t.contains("Authors: me") && t.contains("Registered: 1") && t.contains("Declared: 1"), t);
        PlayerMock guest = server.addPlayer("Guest");
        guest.addAttachment(plugin, "pluginmanager.info", true);
        PluginInfoMenu limited = new PluginInfoMenu(gui, data, info("Foo", true, false));
        limited.open(guest);
        assertEquals(-1, slotOf(limited, "Configuration files"));
        assertEquals(-1, slotOf(limited, "Backups"));
        assertTrue(slotOf(limited, "Commands") >= 0, "commands and permissions need no extra permission");
    }

    @Test
    void menusHaveNoActionThatReloadsOrChangesOtherPlugins() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        try (var in = NexusPluginManager.class.getResourceAsStream("/menus.yml")) {
            yaml.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
        Set<String> actions = new java.util.TreeSet<>();
        collect(yaml, actions);
        Set<String> allowed = Set.of("plugins", "integrations", "dependencies", "errors", "performance", "configs", "backups", "updates",
                "reload-self", "cycle-filter", "overlaps", "toggle-notes", "clear-errors", "refresh", "validate", "backup-now", "verify",
                "restore", "delete", "check", "integration", "commands", "permissions", "search", "back", "close", "previous-page", "next-page");
        assertTrue(allowed.containsAll(actions), "unexpected actions: " + actions.stream().filter(a -> !allowed.contains(a)).toList());
        assertFalse(actions.stream().anyMatch(a -> a.contains("reload") && !a.equals("reload-self")));
        assertFalse(actions.stream().anyMatch(a -> a.startsWith("command:")), "buttons never run commands");
    }

    private static void collect(org.bukkit.configuration.ConfigurationSection section, Set<String> out) {
        for (String key : section.getKeys(false)) {
            Object v = section.get(key);
            if (v instanceof org.bukkit.configuration.ConfigurationSection s) {
                collect(s, out);
            } else if (key.equals("action") && v instanceof String a) {
                out.add(a);
            }
        }
    }

    @Test
    void menusNeverMentionConfigurationValues() throws Exception {
        // Every menu is opened and its whole text searched for the secret value in the Shop config file.
        List<Menu> menus = new ArrayList<>();
        GuiData data = realData();
        menus.add(new MainMenu(gui, data));
        menus.add(new PluginsMenu(gui, data));
        menus.add(new PluginInfoMenu(gui, data, data.plugin("Shop").orElseThrow()));
        menus.add(new IntegrationsMenu(gui, data));
        menus.add(new DependenciesMenu(gui, data, null));
        menus.add(new ErrorsMenu(gui, null));
        menus.add(new PerformanceMenu(gui));
        menus.add(new ConfigPluginsMenu(gui, data));
        menus.add(new ConfigFilesMenu(gui, "Shop", shopFolder, ConfigScanner.scan(shopFolder, 100, 2048 * 1024L)));
        menus.add(new UpdatesMenu(gui));
        for (Menu m : menus) {
            m.open(admin);
            String t = allText(m);
            assertFalse(t.contains("hunter2") || t.contains("database-password") || t.toLowerCase().contains("jdbc:"), m.getClass().getSimpleName() + ": " + t);
            assertFalse(m.items().isEmpty(), m.getClass().getSimpleName() + " is empty");
        }
    }

    @Test
    void commandOpensTheDashboardForPlayersAndTextForTheConsole() throws Exception {
        server.dispatchCommand(admin, "pm");
        settle();
        assertInstanceOf(MainMenu.class, openMenu(admin));
        var console = server.getConsoleSender();
        server.dispatchCommand(console, "pm");
        assertNotNull(console.nextComponentMessage());
        server.dispatchCommand(admin, "pm gui backups");
        settle();
        assertInstanceOf(BackupsMenu.class, openMenu(admin));
        PlayerMock guest = server.addPlayer("Guest");
        server.dispatchCommand(guest, "pm gui backups");
        settle();
        assertFalse(openMenu(guest) instanceof BackupsMenu);
    }

    @Test
    void listDataIsReusedWithinTheCacheWindow() throws Exception {
        GuiData first = realData();
        GuiData[] second = new GuiData[1];
        gui.loadData(false, d -> second[0] = d);
        assertSame(first, second[0], "served from the cache without a rescan");
    }
}
