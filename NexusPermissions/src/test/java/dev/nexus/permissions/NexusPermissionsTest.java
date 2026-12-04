package dev.nexus.permissions;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.permissions.integration.VaultHook;
import dev.nexus.permissions.menu.PermsMenus;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.storage.PermissionStore;
import net.kyori.adventure.text.Component;
import net.milkbowl.vault.chat.Chat;
import net.milkbowl.vault.permission.Permission;
import org.bukkit.Location;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusPermissionsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusPermissions plugin;
    private WorldMock world;
    private ConsoleCommandSenderMock console;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusPermissions.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        console = (ConsoleCommandSenderMock) server.getConsoleSender();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    /** Lets database work and the main-thread steps after it finish (a change is write, reload, apply). */
    private void settle() throws Exception {
        for (int i = 0; i < 4; i++) {
            assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(1);
        }
    }

    private String run(String command) throws Exception {
        drain();
        server.dispatchCommand(console, command);
        settle();
        return drain();
    }

    /** Runs ticks until the console got a line containing {@code text} (async work like imports), max 5 s. */
    private String await(String text) throws Exception {
        StringBuilder sb = new StringBuilder();
        long until = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < until) {
            settle();
            sb.append(drain());
            if (sb.toString().contains(text)) {
                break;
            }
            Thread.sleep(10);
        }
        return sb.toString();
    }

    private String drain() {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = console.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        settle();
        return p;
    }

    @Test
    void newPlayersGetTheDefaultGroup() throws Exception {
        run("perms group default permission set essentials.spawn");
        PlayerMock steve = join("Steve");
        assertTrue(steve.hasPermission("essentials.spawn"));
        assertTrue(steve.hasPermission("group.default"));
        assertEquals("default", plugin.manager().result(steve.getUniqueId()).orElseThrow().primaryGroup());
        assertFalse(steve.hasPermission("essentials.fly"));
    }

    @Test
    void groupsParentsAndWeightsThroughCommands() throws Exception {
        PlayerMock steve = join("Steve");
        assertTrue(run("perms creategroup vip 10").contains("Created group vip"));
        assertTrue(run("perms creategroup vip 10").contains("already exists"));
        run("perms group vip permission set essentials.fly");
        run("perms group default permission set essentials.fly false");
        assertFalse(steve.hasPermission("essentials.fly"));
        assertTrue(run("perms user Steve parent add vip").contains("now inherits vip"));
        assertTrue(steve.hasPermission("essentials.fly"), "vip (weight 10) beats default (0)");
        assertTrue(steve.hasPermission("group.vip"));
        // parent add keeps the default group; parent set makes vip the only group.
        run("perms group default permission set essentials.spawn");
        assertTrue(steve.hasPermission("essentials.spawn"));
        assertTrue(run("perms user Steve parent set vip").contains("only in vip"));
        assertFalse(steve.hasPermission("essentials.spawn"));
        assertFalse(steve.hasPermission("group.default"));
        run("perms group vip parent add default");
        assertTrue(steve.hasPermission("essentials.spawn"));
        // Loops are refused.
        assertTrue(run("perms group default parent add vip").contains("Not allowed"));
        // A negative player node beats every group.
        run("perms user Steve permission set essentials.fly false");
        assertFalse(steve.hasPermission("essentials.fly"));
        run("perms user Steve permission unset essentials.fly");
        assertTrue(steve.hasPermission("essentials.fly"));
        String info = run("perms user Steve info");
        assertTrue(info.contains("Primary group: vip"), info);
    }

    @Test
    void wildcardsCoverDeclaredPermissions() throws Exception {
        PlayerMock steve = join("Steve");
        run("perms group default permission set nexusperms.*");
        assertTrue(steve.hasPermission("nexusperms.command.group"), "declared in plugin.yml");
        run("perms group default permission set nexusperms.command.import false");
        assertFalse(steve.hasPermission("nexusperms.command.import"));
        assertTrue(steve.hasPermission("nexusperms.command.export"));
    }

    @Test
    void worldAndServerContexts() throws Exception {
        WorldMock nether = server.addSimpleWorld("world_nether");
        PlayerMock steve = join("Steve");
        run("perms user Steve permission set essentials.fly true world=world_nether");
        run("perms user Steve permission set kits.pvp true server=survival");
        assertFalse(steve.hasPermission("essentials.fly"));
        assertFalse(steve.hasPermission("kits.pvp"), "this server is 'main'");
        Location from = steve.getLocation();
        steve.teleport(new Location(nether, 0, 64, 0));
        server.getPluginManager().callEvent(new PlayerChangedWorldEvent(steve, from.getWorld()));
        assertTrue(steve.hasPermission("essentials.fly"));
        assertTrue(run("perms check Steve essentials.fly").contains("has essentials.fly"));
    }

    @Test
    void temporaryNodesExpireOnTheirOwn() throws Exception {
        PlayerMock steve = join("Steve");
        plugin.manager().setUserNode(steve.getUniqueId(), PermNode.of("temp.perm", true).withExpiry(System.currentTimeMillis() + 1200));
        settle();
        assertTrue(steve.hasPermission("temp.perm"));
        Thread.sleep(1300);
        server.getScheduler().performTicks(20);
        assertFalse(steve.hasPermission("temp.perm"));
        assertTrue(run("perms user Steve permission settemp fly.temp true 1h").contains("for 1 hour")
                || steve.hasPermission("fly.temp"));
        assertTrue(steve.hasPermission("fly.temp"));
        assertTrue(run("perms user Steve permission settemp fly.temp true").contains("Add a duration"));
    }

    @Test
    void tracksPromoteAndDemote() throws Exception {
        PlayerMock steve = join("Steve");
        run("perms creategroup helper 10");
        run("perms creategroup mod 20");
        run("perms createtrack staff");
        run("perms track staff append default");
        run("perms track staff append helper");
        assertTrue(run("perms track staff append mod").contains("default > helper > mod"));
        assertTrue(run("perms promote Steve staff").contains("Promoted Steve to helper"));
        assertTrue(steve.hasPermission("group.helper"));
        assertFalse(steve.hasPermission("group.default"));
        run("perms promote Steve staff");
        assertTrue(steve.hasPermission("group.mod"));
        assertTrue(run("perms promote Steve staff").contains("end of track"));
        assertTrue(run("perms demote Steve staff").contains("Demoted Steve to helper"));
        assertTrue(steve.hasPermission("group.helper"));
        assertFalse(steve.hasPermission("group.mod"));
    }

    @Test
    void deletingAGroupNeedsConfirmAndTheDefaultGroupStays() throws Exception {
        PlayerMock steve = join("Steve");
        run("perms creategroup vip 10");
        run("perms user Steve parent add vip");
        assertTrue(run("perms deletegroup vip").contains("confirm"));
        assertTrue(plugin.manager().group("vip").isPresent());
        run("perms deletegroup vip confirm");
        assertTrue(plugin.manager().group("vip").isEmpty());
        assertFalse(steve.hasPermission("group.vip"));
        assertTrue(steve.hasPermission("group.default"), "back to the default group");
        assertTrue(run("perms deletegroup default confirm").contains("Not allowed"));
    }

    @Test
    void changesFromAnotherServerAreApplied() throws Exception {
        PlayerMock steve = join("Steve");
        plugin.manager().pollChanges();
        settle();
        // Another server (different instance id) writes to the shared database.
        PermissionStore store = plugin.store();
        core.database().transaction(c -> {
            store.setNode(c, PermissionStore.USER, steve.getUniqueId().toString(), PermNode.of("remote.perm", true));
            store.logChange(c, PermissionStore.USER, steve.getUniqueId().toString(), "other-server");
            store.setNode(c, PermissionStore.GROUP, "default", PermNode.of("remote.group", true));
            store.logChange(c, PermissionStore.GROUP, "default", "other-server");
            return null;
        });
        assertFalse(steve.hasPermission("remote.perm"));
        plugin.manager().pollChanges();
        settle();
        assertTrue(steve.hasPermission("remote.perm"));
        assertTrue(steve.hasPermission("remote.group"));
        // A full reload request ('a') from another server reloads everything.
        core.database().transaction(c -> {
            store.unsetNode(c, PermissionStore.USER, steve.getUniqueId().toString(), PermNode.of("remote.perm", true));
            store.logChange(c, PermissionStore.ALL, "*", "other-server");
            return null;
        });
        plugin.manager().pollChanges();
        settle();
        assertFalse(steve.hasPermission("remote.perm"));
        // Our own changes in the log are skipped (already applied).
        run("perms user Steve permission set own.perm");
        assertTrue(steve.hasPermission("own.perm"));
        plugin.manager().pollChanges();
        settle();
        assertTrue(steve.hasPermission("own.perm"));
    }

    @Test
    void vaultChatPlaceholdersAndCoreMeta() throws Exception {
        PlayerMock steve = join("Steve");
        run("perms creategroup vip 10");
        run("perms group vip meta setprefix 10 \"&a[VIP] \"");
        run("perms group vip meta set homes 5");
        run("perms user Steve parent add vip");
        VaultHook hook = new VaultHook(plugin);
        hook.register();
        Permission perms = server.getServicesManager().load(Permission.class);
        Chat chat = server.getServicesManager().load(Chat.class);
        assertNotNull(perms);
        assertNotNull(chat);
        assertEquals("NexusPermissions", perms.getName());
        assertTrue(perms.playerInGroup((String) null, steve, "vip"));
        assertEquals("vip", perms.getPrimaryGroup(steve));
        assertEquals("&a[VIP] ", chat.getPlayerPrefix(steve), "trailing space kept");
        assertEquals("&a[VIP] ", chat.getGroupPrefix((String) null, "vip"));
        assertEquals(5, chat.getPlayerInfoInteger(steve, "homes", 1));
        assertTrue(List.of(perms.getGroups()).contains("vip"));
        perms.playerAdd((String) null, steve, "vault.added");
        settle();
        assertTrue(steve.hasPermission("vault.added"));
        perms.groupAdd((String) null, "vip", "vault.group");
        settle();
        assertTrue(perms.groupHas((String) null, "vip", "vault.group"));
        assertTrue(steve.hasPermission("vault.group"));
        chat.setPlayerSuffix(steve, " ✦");
        settle();
        assertEquals(" ✦", chat.getPlayerSuffix(steve));
        // Offline players are loaded from the database.
        PlayerMock alex = join("Alex");
        UUID alexId = alex.getUniqueId();
        run("perms user Alex parent add vip");
        alex.disconnect();
        settle();
        assertTrue(plugin.manager().user(alexId).isEmpty(), "not cached once offline");
        assertTrue(perms.playerInGroup("world", server.getOfflinePlayer(alexId), "vip"));
        hook.unregister();

        assertEquals("&a[VIP] ", core.placeholders().resolve(steve, "perms_prefix"));
        assertEquals("vip", core.placeholders().resolve(steve, "perms_primary_group"));
        assertEquals("5", core.placeholders().resolve(steve, "perms_meta_homes"));
        assertEquals("true", core.placeholders().resolve(steve, "perms_in_group_vip"));
        assertEquals("5", core.permissions().meta(steve, "homes"));
        assertEquals(5, core.permissions().getLimit(steve, "nexushomes.limit.", "homes", 1));
    }

    @Test
    void exportAndImportWithBackup() throws Exception {
        PlayerMock steve = join("Steve");
        run("perms creategroup vip 10");
        run("perms group vip permission set essentials.fly");
        run("perms user Steve parent add vip");
        String out = run("perms export test");
        assertTrue(out.contains("Exported"), out);
        Path file = plugin.getDataFolder().toPath().resolve("exports/test.json.gz");
        assertTrue(Files.isRegularFile(file));
        // Change things, then import the export: vip and Steve go back to how they were.
        run("perms group vip permission unset essentials.fly");
        run("perms user Steve parent remove vip");
        assertFalse(steve.hasPermission("essentials.fly"));
        String preview = run("perms import test.json.gz") + await("to go ahead");
        assertTrue(preview.contains("confirm"), preview);
        assertFalse(steve.hasPermission("essentials.fly"), "a preview changes nothing");
        String done = run("perms import test.json.gz confirm") + await("Imported");
        assertTrue(done.contains("Imported"), done);
        assertTrue(steve.hasPermission("essentials.fly"));
        try (var list = Files.list(plugin.getDataFolder().toPath().resolve("exports"))) {
            assertTrue(list.anyMatch(p -> p.getFileName().toString().startsWith("before-import-")), "backup made first");
        }
    }

    @Test
    void importsALuckPermsExport() throws Exception {
        PlayerMock steve = join("Steve");
        Path lp = plugin.getDataFolder().toPath().getParent().resolve("LuckPerms");
        Files.createDirectories(lp);
        String json = SnapshotTest.LUCKPERMS.replace("11111111-2222-3333-4444-555555555555", steve.getUniqueId().toString());
        try (var outStream = new java.util.zip.GZIPOutputStream(Files.newOutputStream(lp.resolve("lp.json.gz")))) {
            outStream.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        String preview = run("perms import lp") + await("to go ahead");
        assertTrue(preview.contains("LuckPerms export"), preview);
        assertTrue((run("perms import lp confirm") + await("Imported")).contains("Imported"));
        assertEquals(20, plugin.manager().group("vip").orElseThrow().weight());
        assertTrue(steve.hasPermission("group.vip"));
        assertTrue(steve.hasPermission("essentials.spawn"), "vip inherits default");
        assertEquals("&7[Member] ", plugin.manager().result(steve.getUniqueId()).orElseThrow().prefix());
        assertEquals(List.of("default", "vip"), plugin.manager().track("staff").orElseThrow().groups());
    }

    @Test
    void editorMenuEditsAGroup() throws Exception {
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        run("perms creategroup vip 10");
        run("perms group vip permission set essentials.fly");
        admin.performCommand("perms");
        settle();
        Inventory top = admin.getOpenInventory().getTopInventory();
        assertTrue(top.getHolder() instanceof dev.nexus.menus.PaginatedMenu, "groups menu open");
        click(admin, slotNamed(admin, "vip"), ClickType.LEFT);
        int node = slotNamed(admin, "essentials.fly");
        assertTrue(node >= 0, "the group's node is listed");
        // Left click flips the permission to false.
        click(admin, node, ClickType.LEFT);
        settle();
        assertEquals(Boolean.FALSE, plugin.manager().calculateGroup("vip", "world").value("essentials.fly"));
        // Right click asks to confirm, then removes it.
        click(admin, slotNamed(admin, "essentials.fly"), ClickType.RIGHT);
        assertTrue(admin.getOpenInventory().getTopInventory().getHolder() instanceof ConfirmMenu);
        ((ConfirmMenu) admin.getOpenInventory().getTopInventory().getHolder()).confirm(admin);
        settle();
        assertTrue(plugin.manager().group("vip").orElseThrow().nodes().isEmpty());
        PermsMenus.openGroups(plugin, admin, 0);
        assertTrue(slotNamed(admin, "vip") >= 0);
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

    private void click(PlayerMock p, int slot, ClickType type) {
        assertTrue(slot >= 0, "slot exists");
        p.simulateInventoryClick(p.getOpenInventory(), type, slot);
        server.getScheduler().performTicks(1);
    }
}
