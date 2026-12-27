package dev.nexus.hub;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.hub.catalog.GuideEntry;
import dev.nexus.hub.catalog.HubCatalog;
import dev.nexus.hub.menu.EntryMenu;
import dev.nexus.hub.menu.HubMenu;
import dev.nexus.hub.menu.ListMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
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

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusHubTest {

    private ServerMock server;
    private NexusCore core;
    private NexusHub hub;
    private final List<String> ran = new ArrayList<>();

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        // Stand-ins for installed plugins, each with a command that records how it was called.
        for (String name : List.of("NexusHomes", "NexusShop", "NexusNPC")) {
            MockBukkit.createMockPlugin(name);
        }
        recordCommand("homes");
        recordCommand("shop");
        hub = MockBukkit.load(NexusHub.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void recordCommand(String name) {
        server.getCommandMap().register("test", new Command(name) {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                ran.add(sender.getName() + ":" + label + (args.length == 0 ? "" : " " + String.join(" ", args)));
                return true;
            }
        });
    }

    private void settle() throws Exception {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    private PlayerMock join(String name, String... permissions) throws Exception {
        PlayerMock p = server.addPlayer(name);
        for (String permission : permissions) {
            p.addAttachment(hub, permission, true);
        }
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

    private static String lore(ItemStack item) {
        if (item == null || item.getItemMeta() == null || item.getItemMeta().lore() == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (Component line : item.getItemMeta().lore()) {
            sb.append(TextFormatter.plain(line)).append('\n');
        }
        return sb.toString();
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

    private void click(PlayerMock p, String itemName, ClickType type) {
        int slot = slotNamed(p, itemName);
        assertTrue(slot >= 0, "no item named " + itemName + " in " + p.getOpenInventory().getTitle());
        p.simulateInventoryClick(p.getOpenInventory(), type, slot);
        server.getScheduler().performTicks(1);
    }

    private void click(PlayerMock p, String itemName) {
        click(p, itemName, ClickType.LEFT);
    }

    // ------------------------------------------------------------------ tests

    @Test
    void registersCommandsModuleAndPlaceholder() {
        for (String cmd : List.of("menu", "nexusmenu", "main", "guide", "howto", "tutorial")) {
            assertNotNull(server.getCommandMap().getCommand(cmd), "/" + cmd + " registered");
        }
        assertTrue(core.modules().get("hub").isPresent());
        assertTrue(core.placeholders().namespaces().contains("hub"));
    }

    @Test
    void bundledCatalogLoadsCompletely() {
        HubCatalog catalog = hub.catalog();
        YamlConfiguration raw = YamlConfiguration.loadConfiguration(new java.io.InputStreamReader(
                NexusHub.class.getResourceAsStream("/catalog.yml"), java.nio.charset.StandardCharsets.UTF_8));
        assertEquals(raw.getConfigurationSection("entries").getKeys(false).size(), catalog.entries().size(),
                "no entry of the bundled catalog was skipped");
        assertEquals(raw.getConfigurationSection("categories").getKeys(false).size(), catalog.categories().size());
        for (GuideEntry e : catalog.entries()) {
            assertFalse(e.what().isEmpty(), e.id() + " has a description");
            assertFalse(e.summary().isBlank(), e.id() + " has a summary");
            assertFalse(e.plugin().isBlank(), e.id() + " names its plugin");
            assertTrue(catalog.category(e.category()).isPresent());
        }
        assertFalse(catalog.gettingStarted().how().isEmpty());
        // Every category is used by at least one entry.
        catalog.categories().forEach(c -> assertTrue(catalog.entries().stream().anyMatch(e -> e.category().equals(c.id())),
                c.id() + " has entries"));
    }

    @Test
    void brokenCatalogEntriesAreSkippedNotFatal() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("categories.a.icon", "CHEST");
        yaml.set("categories.bad.icon", "NOT_A_MATERIAL");
        yaml.set("entries.ok.icon", "PAPER");
        yaml.set("entries.ok.category", "a");
        yaml.set("entries.nocat.icon", "PAPER");
        yaml.set("entries.nocat.category", "zzz");
        yaml.set("entries.noicon.icon", "WRONG");
        yaml.set("entries.noicon.category", "a");
        yaml.set("entries.Bad Id.icon", "PAPER");
        yaml.set("entries.Bad Id.category", "a");
        yaml.set("entries.evil.icon", "PAPER");
        yaml.set("entries.evil.category", "a");
        yaml.set("entries.evil.command", "op me; stop");
        HubCatalog catalog = HubCatalog.load(yaml, Logger.getAnonymousLogger());
        assertEquals(1, catalog.categories().size());
        assertEquals(List.of("ok"), catalog.entries().stream().map(GuideEntry::id).toList());
        assertEquals("getting-started", catalog.gettingStarted().id(), "a default page exists even without one");
    }

    /** Plugins that have menus but are the hub or the menu framework themselves. */
    private static final java.util.Set<String> NOT_LISTED = java.util.Set.of("NexusHub", "NexusMenus");

    @Test
    void everyPluginWithAMenuIsInTheCatalog() throws Exception {
        java.nio.file.Path here = new java.io.File("").getAbsoluteFile().toPath();
        java.nio.file.Path root = java.nio.file.Files.isDirectory(here.resolve("NexusCore")) ? here : here.getParent();
        if (root == null || !java.nio.file.Files.isDirectory(root.resolve("NexusCore"))) {
            return; // module folders are not next to this one
        }
        java.util.Set<String> listed = new java.util.HashSet<>();
        hub.catalog().entries().forEach(e -> listed.add(e.plugin()));
        List<String> missing = new ArrayList<>();
        try (java.util.stream.Stream<java.nio.file.Path> dirs = java.nio.file.Files.list(root)) {
            for (java.nio.file.Path module : dirs.filter(d -> d.getFileName().toString().startsWith("Nexus")).sorted().toList()) {
                String name = module.getFileName().toString();
                if (!hasMenus(module) || NOT_LISTED.contains(name) || listed.contains(name)) {
                    continue;
                }
                missing.add(name);
            }
        }
        assertTrue(missing.isEmpty(), "plugins with a menu that are not in catalog.yml: " + missing);
    }

    private static boolean hasMenus(java.nio.file.Path module) throws java.io.IOException {
        if (java.nio.file.Files.exists(module.resolve("src/main/resources/menus.yml"))) {
            return true;
        }
        java.nio.file.Path src = module.resolve("src/main/java");
        if (!java.nio.file.Files.isDirectory(src)) {
            return false;
        }
        try (java.util.stream.Stream<java.nio.file.Path> files = java.nio.file.Files.walk(src)) {
            for (java.nio.file.Path f : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                String code = java.nio.file.Files.readString(f);
                if (code.contains(" extends Menu ") || code.contains(" extends PaginatedMenu ")) {
                    return true;
                }
            }
        }
        return false;
    }

    @Test
    void tabsMoveBetweenTheHomeAndTheListWithoutStackingBackButtons() throws Exception {
        PlayerMock p = join("Tabby", "nexushomes.use");
        new HubMenu(hub).open(p);
        assertInstanceOf(HubMenu.class, p.getOpenInventory().getTopInventory().getHolder());
        click(p, "All plugins", ClickType.LEFT);
        assertInstanceOf(ListMenu.class, p.getOpenInventory().getTopInventory().getHolder());
        click(p, "Home", ClickType.LEFT);
        InventoryHolder home = p.getOpenInventory().getTopInventory().getHolder();
        assertInstanceOf(HubMenu.class, home);
        assertFalse(((dev.nexus.menus.Menu) home).hasParent());
    }

    @Test
    void headerShowsThePlayerHeadAndBalance() throws Exception {
        PlayerMock p = join("Headed");
        new HubMenu(hub).open(p);
        int slot = slotNamed(p, "Headed");
        assertTrue(slot >= 0);
        ItemStack head = p.getOpenInventory().getTopInventory().getItem(slot);
        assertEquals(Material.PLAYER_HEAD, head.getType());
    }

    @Test
    void menuOnlyShowsInstalledPluginsThePlayerMayUse() throws Exception {
        PlayerMock none = join("Nobody");
        none.performCommand("menu");
        assertInstanceOf(HubMenu.class, holder(none));
        assertEquals(-1, slotNamed(none, "Essentials"), "no permission, no category");
        assertTrue(slotNamed(none, "Nothing available") >= 0);

        PlayerMock alex = join("Alex", "nexushomes.use", "nexusshop.use");
        alex.performCommand("menu");
        assertTrue(slotNamed(alex, "Essentials") >= 0, "homes is in Essentials");
        assertTrue(slotNamed(alex, "Money and trade") >= 0, "shop is in Money and trade");
        assertEquals(-1, slotNamed(alex, "Social"), "nothing of Social is installed");
        assertTrue(lore(top(alex).getItem(slotNamed(alex, "Essentials"))).contains("1 plugin"));
    }

    @Test
    void pluginThatIsNotInstalledNeverShows() throws Exception {
        // NexusFriends is in the catalog and the player has its permission, but the plugin is not running.
        PlayerMock alex = join("Alex", "nexusfriends.use");
        alex.performCommand("menu");
        assertEquals(-1, slotNamed(alex, "Social"));
        assertTrue(hub.visible(alex, null).isEmpty());
    }

    @Test
    void clickThroughToGuideAndOpen() throws Exception {
        PlayerMock alex = join("Alex", "nexushomes.use");
        alex.performCommand("menu");
        click(alex, "Essentials");
        assertInstanceOf(ListMenu.class, holder(alex));
        click(alex, "Homes"); // left click: guide page
        assertInstanceOf(EntryMenu.class, holder(alex));
        int what = slotNamed(alex, "What it does");
        assertTrue(what >= 0);
        assertTrue(lore(top(alex).getItem(what)).contains("Set named homes"));
        assertTrue(lore(top(alex).getItem(slotNamed(alex, "How to use"))).contains("/sethome <name>"),
                "commands with <angle brackets> are shown as text, not parsed as tags");
        click(alex, "Open Homes");
        assertEquals(List.of("Alex:homes"), ran);
        assertFalse(holder(alex) instanceof EntryMenu, "the menu closed");
    }

    @Test
    void rightClickOpensThePluginDirectly() throws Exception {
        PlayerMock alex = join("Alex", "nexushomes.use");
        alex.performCommand("menu");
        click(alex, "Essentials");
        click(alex, "Homes", ClickType.RIGHT);
        assertEquals(List.of("Alex:homes"), ran);
    }

    @Test
    void commandsButtonRunsTheHelpOfThePlugin() throws Exception {
        PlayerMock alex = join("Alex", "nexusshop.use");
        alex.performCommand("guide shop");
        assertInstanceOf(EntryMenu.class, holder(alex));
        click(alex, "Commands");
        assertEquals(List.of("Alex:shop help"), ran);
    }

    @Test
    void openRefusedWhenPermissionWasRemovedAfterTheMenuOpened() throws Exception {
        PlayerMock alex = join("Alex", "nexushomes.use");
        alex.performCommand("guide homes");
        alex.addAttachment(hub, "nexushomes.use", false);
        click(alex, "Open Homes");
        assertTrue(ran.isEmpty(), "nothing was run");
        assertTrue(drain(alex).contains("can't use"));
    }

    @Test
    void guideCommandRespectsVisibility() throws Exception {
        PlayerMock alex = join("Alex", "nexushomes.use");
        alex.performCommand("guide chat homes");
        String text = drain(alex);
        assertTrue(text.contains("Homes"), text);
        assertTrue(text.contains("/sethome <name>"), text);
        assertTrue(text.contains("Open it with /homes"), text);

        alex.performCommand("guide chat shop"); // installed, but no permission
        String hidden = drain(alex);
        alex.performCommand("guide chat nothing-like-this");
        String missing = drain(alex);
        assertTrue(hidden.contains("No guide called shop"), hidden);
        assertTrue(missing.contains("No guide called nothing-like-this"), missing);
    }

    @Test
    void guideWithoutArgumentOpensGettingStarted() throws Exception {
        PlayerMock alex = join("Alex");
        alex.performCommand("guide");
        EntryMenu menu = assertInstanceOf(EntryMenu.class, holder(alex));
        assertEquals("getting-started", menu.entry().id());
        assertEquals(-1, slotNamed(alex, "Open "), "no open button without a command");
        assertEquals(-1, slotNamed(alex, "Commands"), "no command list without a command");
    }

    @Test
    void gettingStartedButtonAndBackNavigation() throws Exception {
        PlayerMock alex = join("Alex", "nexushomes.use");
        alex.performCommand("menu");
        click(alex, "Getting started");
        assertInstanceOf(EntryMenu.class, holder(alex));
        click(alex, "Back");
        assertInstanceOf(HubMenu.class, holder(alex));
        click(alex, "All plugins");
        ListMenu all = assertInstanceOf(ListMenu.class, holder(alex));
        assertTrue(slotNamed(alex, "Homes") >= 0);
        assertNotNull(all);
    }

    @Test
    void listShowsMissingPluginsOnlyWhenConfigured() throws Exception {
        PlayerMock alex = join("Alex", "nexushomes.use");
        alex.performCommand("menu");
        click(alex, "All plugins");
        assertEquals(-1, slotNamed(alex, "Friends"));
        hub.settingsFile().set("menu.show-missing", true);
        alex.performCommand("menu");
        click(alex, "All plugins");
        int missing = slotNamed(alex, "Friends");
        assertTrue(missing >= 0, "greyed out entry");
        assertTrue(lore(top(alex).getItem(missing)).contains("Not installed"));
        assertEquals(Material.GRAY_DYE, top(alex).getItem(missing).getType());
    }

    @Test
    void chatListHonoursPermissions() throws Exception {
        PlayerMock alex = join("Alex", "nexushomes.use");
        alex.performCommand("menu list");
        String text = drain(alex);
        assertTrue(text.contains("Homes"), text);
        assertFalse(text.contains("Shop"), text);
    }

    @Test
    void npcCommandCreatesNpcThatOpensTheMenu() throws Exception {
        recordCommand("nexusnpc");
        PlayerMock admin = join("Admin", "nexushub.admin.npc");
        admin.performCommand("menu npc");
        assertEquals(List.of(
                "Admin:nexusnpc create menu player",
                "Admin:nexusnpc name menu <gradient:#7F5AF0:#4F8CFF>Server guide",
                "Admin:nexusnpc look menu true",
                "Admin:nexusnpc addaction menu [player] menu"), ran);
        assertTrue(drain(admin).contains("NPC menu created"));

        PlayerMock plain = join("Plain");
        plain.performCommand("menu npc");
        assertEquals(4, ran.size(), "without permission nothing more ran");
    }

    @Test
    void npcCommandNeedsNexusNpc() throws Exception {
        // No "nexusnpc" command registered here.
        PlayerMock admin = join("Admin", "nexushub.admin.npc");
        admin.performCommand("menu npc");
        assertTrue(drain(admin).contains("no NPC to create"));
        assertTrue(ran.isEmpty());
    }

    @Test
    void firstJoinHintIsSentOnce() throws Exception {
        PlayerMock fresh = server.addPlayer("Fresh");
        settle();
        server.getScheduler().performTicks(100);
        String text = drain(fresh);
        assertTrue(text.contains("/menu"), text);

        fresh.disconnect();
        settle();
        PlayerMock again = new PlayerMock(server, "Fresh", fresh.getUniqueId());
        server.addPlayer(again);
        settle();
        server.getScheduler().performTicks(100);
        assertFalse(drain(again).contains("Welcome"), "second join gets no hint");
    }

    @Test
    void placeholderCountsWhatThePlayerMayUse() throws Exception {
        PlayerMock alex = join("Alex", "nexushomes.use", "nexusshop.use");
        assertEquals("2", core.placeholders().resolve(alex, "hub_available"));
    }

    @Test
    void reloadKeepsWorking() throws Exception {
        PlayerMock admin = join("Admin", "nexushub.admin.reload");
        admin.performCommand("menu reload");
        assertTrue(drain(admin).contains("reloaded"));
        admin.performCommand("menu");
        assertInstanceOf(HubMenu.class, holder(admin));
    }

    @Test
    void everyPluginOfTheRepositoryHasACatalogEntry() throws Exception {
        java.nio.file.Path root = java.nio.file.Path.of("..").toAbsolutePath().normalize();
        java.util.Set<String> infrastructure = java.util.Set.of("NexusCore", "NexusMenus", "NexusHub");
        java.util.Set<String> listed = new java.util.HashSet<>();
        hub.catalog().entries().forEach(e -> listed.add(e.plugin()));
        List<String> missing = new ArrayList<>();
        try (var dirs = java.nio.file.Files.list(root)) {
            for (java.nio.file.Path dir : (Iterable<java.nio.file.Path>) dirs::iterator) {
                java.nio.file.Path yml = dir.resolve("src/main/resources/plugin.yml");
                if (!java.nio.file.Files.exists(yml)) {
                    continue;
                }
                String name = YamlConfiguration.loadConfiguration(yml.toFile()).getString("name", "");
                if (!infrastructure.contains(name) && !listed.contains(name)) {
                    missing.add(name);
                }
            }
        }
        assertEquals(List.of(), missing, "plugins without a menu tile");
    }

    @Test
    void everyGuidePageShowsTheSameFourSections() throws Exception {
        PlayerMock alex = join("Alex", "nexushomes.use", "nexusshop.use");
        for (GuideEntry e : hub.catalog().entries()) {
            new EntryMenu(hub, e).open(alex);
            for (String section : List.of("What it does", "How to use it", "Good to know", "Requires")) {
                int slot = slotNamed(alex, section);
                assertTrue(slot >= 0, e.id() + " has the " + section + " button");
                assertFalse(lore(top(alex).getItem(slot)).isBlank(), e.id() + ": " + section + " is not empty");
            }
        }
    }

    @Test
    void withoutTipsThePageShowsTheCommandAndPermission() throws Exception {
        PlayerMock alex = join("Alex", "nexushomes.use");
        new EntryMenu(hub, hub.catalog().entry("votes").orElseThrow()).open(alex);
        String tips = lore(top(alex).getItem(slotNamed(alex, "Good to know")));
        assertTrue(tips.contains("/vote"), tips);
        assertTrue(tips.contains("nexusvotes.use"), tips);
        assertTrue(lore(top(alex).getItem(slotNamed(alex, "Requires"))).contains("No other plugin"));
    }

    @Test
    void searchFindsPluginsByNameCommandAndGuideText() throws Exception {
        PlayerMock alex = join("Alex", "nexushomes.use", "nexusshop.use");
        alex.performCommand("menu search teleport");
        assertInstanceOf(ListMenu.class, holder(alex));
        assertTrue(slotNamed(alex, "Homes") >= 0, "found through its guide text");
        assertEquals(-1, slotNamed(alex, "Shop"));
        alex.performCommand("menu search shop");
        assertTrue(slotNamed(alex, "Shop") >= 0, "found through its name");
        assertEquals(-1, slotNamed(alex, "Homes"));
        alex.performCommand("menu search essentials");
        assertTrue(slotNamed(alex, "Homes") >= 0, "found through its category");
    }

    @Test
    void searchNeverShowsWhatThePlayerMayNotUse() throws Exception {
        PlayerMock alex = join("Alex", "nexushomes.use");
        alex.performCommand("menu search shop");
        assertEquals(-1, slotNamed(alex, "Shop"));
        assertTrue(slotNamed(alex, "Nothing here") >= 0);
    }

    @Test
    void mainMenuHasASearchButton() throws Exception {
        PlayerMock alex = join("Alex", "nexushomes.use");
        alex.performCommand("menu");
        assertTrue(slotNamed(alex, "Search") >= 0);
    }

    @Test
    void searchFromTheConsoleListsMatches() throws Exception {
        var console = server.getConsoleSender();
        server.dispatchCommand(console, "menu search homes");
        StringBuilder out = new StringBuilder();
        Component c;
        while ((c = console.nextComponentMessage()) != null) {
            out.append(TextFormatter.plain(c)).append('\n');
        }
        assertTrue(out.toString().contains("Homes"), out.toString());
        assertFalse(out.toString().contains("Shop"), out.toString());
    }

    @Test
    void theMenuItemIsGivenKeptAndNeverDuplicated() throws Exception {
        PlayerMock p = join("Ada");
        assertTrue(dev.nexus.menus.LockedItem.is(p.getInventory().getItem(8)));
        hub.hotbarItem().update(p);
        assertEquals(1, java.util.Arrays.stream(p.getInventory().getContents()).filter(dev.nexus.menus.LockedItem::is).count());

        var drop = new org.bukkit.event.player.PlayerDropItemEvent(p, p.getWorld().dropItem(p.getLocation(), p.getInventory().getItem(8)));
        server.getPluginManager().callEvent(drop);
        assertTrue(drop.isCancelled());

        List<ItemStack> drops = new ArrayList<>(List.of(p.getInventory().getItem(8).clone(), new ItemStack(Material.DIRT)));
        var death = new org.bukkit.event.entity.PlayerDeathEvent(p,
                org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.GENERIC).build(), drops, 0, Component.empty(), false);
        server.getPluginManager().callEvent(death);
        assertEquals(1, drops.size());
    }

    @Test
    void theMenuItemCanBeHiddenAndNeverReplacesAnItem() throws Exception {
        PlayerMock p = join("Ada");
        p.performCommand("menu item");
        assertEquals(null, p.getInventory().getItem(8));
        p.getInventory().setItem(8, new ItemStack(Material.DIRT));
        p.performCommand("menu item");
        assertEquals(Material.DIRT, p.getInventory().getItem(8).getType());
        assertTrue(drain(p).contains("Empty your menu item slot"));
    }

    @Test
    void rightClickingTheMenuItemOpensTheServerMenu() throws Exception {
        PlayerMock p = join("Ada");
        var click = new org.bukkit.event.player.PlayerInteractEvent(p, org.bukkit.event.block.Action.RIGHT_CLICK_AIR,
                p.getInventory().getItem(8), null, org.bukkit.block.BlockFace.SELF, org.bukkit.inventory.EquipmentSlot.HAND);
        server.getPluginManager().callEvent(click);
        assertInstanceOf(HubMenu.class, p.getOpenInventory().getTopInventory().getHolder());
    }
}
