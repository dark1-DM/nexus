package dev.nexus.permissions;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.permissions.menu.RoleMenu;
import dev.nexus.permissions.menu.RolePermissionsMenu;
import dev.nexus.permissions.menu.RolePluginsMenu;
import dev.nexus.permissions.menu.RoleTemplatesMenu;
import dev.nexus.permissions.menu.RolesMenu;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.roles.RoleGuard;
import dev.nexus.permissions.roles.RoleTemplates;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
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

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RolesPanelTest {

    private ServerMock server;
    private NexusCore core;
    private NexusPermissions plugin;
    private ConsoleCommandSenderMock console;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusPermissions.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        console = (ConsoleCommandSenderMock) server.getConsoleSender();
        for (String node : List.of("demo.alpha", "demo.beta", "nexusdemo.admin", "nexusother.admin")) {
            server.getPluginManager().addPermission(new org.bukkit.permissions.Permission(node, "The " + node + " permission"));
        }
        plugin.manager().refreshKnown();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        for (int i = 0; i < 64; i++) { // a role template is one write per node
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

    private String drain() {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = console.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private String drain(PlayerMock p) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = p.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    /** A role editor who is not a full administrator: holds the panel permissions only, plus {@code extra}. */
    private PlayerMock joinDelegate(String name, String... extra) throws Exception {
        PlayerMock p = join(name, false);
        for (String node : List.of("nexusperms.command.roles", "nexusperms.command.group", "nexusperms.command.user")) {
            p.addAttachment(plugin, node, true);
        }
        for (String node : extra) {
            p.addAttachment(plugin, node, true);
        }
        drain(p);
        return p;
    }

    private PlayerMock join(String name, boolean admin) throws Exception {
        PlayerMock p = server.addPlayer(name);
        settle();
        if (admin) {
            p.addAttachment(plugin, "nexusperms.admin", true);
            p.addAttachment(plugin, "nexusperms.command.roles", true);
            p.addAttachment(plugin, "nexusperms.command.group", true);
            p.addAttachment(plugin, "nexusperms.command.user", true);
        }
        drain(p);
        return p;
    }

    private static Inventory top(PlayerMock p) {
        return p.getOpenInventory().getTopInventory();
    }

    private static InventoryHolder holder(PlayerMock p) {
        Inventory inv = top(p);
        return inv == null ? null : inv.getHolder();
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

    private void click(PlayerMock p, String itemName) throws Exception {
        int slot = slotNamed(p, itemName);
        assertTrue(slot >= 0, "a button named '" + itemName + "' exists in " + holder(p));
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, slot);
        settle();
    }

    private Group role(String name) {
        return plugin.manager().group(name).orElseThrow();
    }

    private Optional<PermNode> node(String group, String key) {
        return role(group).nodes().stream().filter(n -> n.key().equals(key)).findFirst();
    }

    @Test
    void createFromATemplateSetsWeightPrefixIconAndPermissions() throws Exception {
        String out = run("roles create support helper");
        assertTrue(out.contains("Created the role support"), out);
        Group g = role("support");
        assertEquals(300, g.weight());
        assertTrue(RoleSupportView.prefix(g).contains("Helper"));
        assertTrue(node("support", "nexuschat.staff").orElseThrow().value());
        assertTrue(g.nodes().stream().anyMatch(n -> n.isMeta() && n.metaKey().equals("icon") && n.metaValue().equals("shield")));
    }

    @Test
    void unknownTemplatesAndBadNamesAreRefused() throws Exception {
        assertTrue(run("roles create x nonsense").contains("no template called nonsense"));
        assertTrue(plugin.manager().group("x").isEmpty());
        assertTrue(run("roles create bad!name").contains("Names may use"));
        run("roles create dupe");
        assertTrue(run("roles create dupe").contains("already exists"));
    }

    @Test
    void theAdminTemplateTokenExpandsToEveryPluginAdminNode() {
        var template = plugin.roleTemplates().get("owner").orElseThrow();
        var keys = RoleTemplates.nodes(template, plugin.manager()).stream().map(PermNode::key).toList();
        assertTrue(keys.contains("nexusdemo.admin"));
        assertTrue(keys.contains("nexusother.admin"));
        assertFalse(keys.contains("demo.alpha"));
        assertTrue(keys.contains("nexuschat.color"));
    }

    @Test
    void ownersNeedThePermissionToOpenThePanel() throws Exception {
        PlayerMock plain = join("Plain", false);
        plain.performCommand("roles");
        settle();
        assertFalse(holder(plain) instanceof RolesMenu);
        PlayerMock owner = join("Owner", true);
        owner.performCommand("roles");
        settle();
        assertInstanceOf(RolesMenu.class, holder(owner));
    }

    @Test
    void newRoleFromTheMenuAsksForANameAndOpensTheRole() throws Exception {
        PlayerMock owner = join("Owner", true);
        owner.performCommand("roles");
        settle();
        click(owner, "New role");
        assertInstanceOf(RoleTemplatesMenu.class, holder(owner));
        click(owner, "Moderator");
        assertTrue(core.chatInput().submit(owner, "mods"));
        settle();
        assertInstanceOf(RoleMenu.class, holder(owner));
        assertEquals(500, role("mods").weight());
        assertTrue(node("mods", "nexuschat.staff").isPresent());
    }

    @Test
    void thePermissionPickerCyclesAllowDenyUnset() throws Exception {
        run("roles create builders");
        PlayerMock owner = join("Owner", true);
        owner.performCommand("roles edit builders");
        settle();
        assertInstanceOf(RoleMenu.class, holder(owner));
        click(owner, "Permissions");
        assertInstanceOf(RolePluginsMenu.class, holder(owner));
        click(owner, "demo");
        assertInstanceOf(RolePermissionsMenu.class, holder(owner));
        click(owner, "demo.alpha");
        assertTrue(node("builders", "demo.alpha").orElseThrow().value());
        click(owner, "demo.alpha");
        assertFalse(node("builders", "demo.alpha").orElseThrow().value());
        click(owner, "demo.alpha");
        assertTrue(node("builders", "demo.alpha").isEmpty());
        click(owner, "Everything of demo");
        assertTrue(node("builders", "demo.*").orElseThrow().value());
    }

    @Test
    void thePrefixColorKeepsTheTextAndChangesTheColor() throws Exception {
        run("roles create staff helper");
        PlayerMock owner = join("Owner", true);
        owner.performCommand("roles edit staff");
        settle();
        click(owner, "Prefix color");
        click(owner, "Blue");
        String prefix = RoleSupportView.prefix(role("staff"));
        assertTrue(prefix.toLowerCase().contains("<#4f8cff>"), prefix);
        assertTrue(prefix.contains("Helper") || prefix.contains("helper"), prefix);
        assertEquals(1, role("staff").nodes().stream().filter(PermNode::isPrefix).count());
    }

    @Test
    void membersCanBeAddedFromThePickerAndRemovedAfterConfirming() throws Exception {
        run("roles create vipers");
        PlayerMock owner = join("Owner", true);
        PlayerMock steve = join("Steve", false);
        owner.performCommand("roles edit vipers");
        settle();
        click(owner, "Members");
        click(owner, "Add an online player");
        click(owner, "Steve");
        assertTrue(steve.hasPermission("group.vipers"));
        assertTrue(drain(owner).contains("Steve now has the role vipers"));
        // the members menu lists him; clicking asks before removing
        assertTrue(slotNamed(owner, "Steve") >= 0);
        click(owner, "Steve");
        click(owner, "Confirm");
        assertFalse(steve.hasPermission("group.vipers"));
    }

    @Test
    void inheritingARoleIsToggledAndLoopsAreRefused() throws Exception {
        run("roles create lower");
        run("roles create upper");
        PlayerMock owner = join("Owner", true);
        owner.performCommand("roles edit upper");
        settle();
        click(owner, "Inherits");
        click(owner, "lower");
        assertTrue(node("upper", "group.lower").isPresent());
        // lower inheriting upper would make a loop
        owner.performCommand("roles edit lower");
        settle();
        click(owner, "Inherits");
        drain(owner);
        click(owner, "upper");
        assertTrue(node("lower", "group.upper").isEmpty());
        assertTrue(drain(owner).contains("Not allowed"));
        // switching it off again
        owner.performCommand("roles edit upper");
        settle();
        click(owner, "Inherits");
        click(owner, "lower");
        assertTrue(node("upper", "group.lower").isEmpty());
    }

    @Test
    void weightIconAndDeleteWork() throws Exception {
        run("roles create temp");
        PlayerMock owner = join("Owner", true);
        owner.performCommand("roles edit temp");
        settle();
        click(owner, "Weight");
        assertTrue(core.chatInput().submit(owner, "42"));
        settle();
        assertEquals(42, role("temp").weight());
        owner.getInventory().setItemInMainHand(new ItemStack(Material.EMERALD));
        click(owner, "Icon");
        assertTrue(role("temp").nodes().stream().anyMatch(n -> n.isMeta() && n.metaKey().equals("icon") && n.metaValue().equals("emerald")));
        click(owner, "Delete role");
        click(owner, "Confirm");
        assertTrue(plugin.manager().group("temp").isEmpty());
        assertNotNull(holder(owner));
    }

    @Test
    void theDefaultRoleCannotBeDeleted() throws Exception {
        PlayerMock owner = join("Owner", true);
        owner.performCommand("roles edit default");
        settle();
        drain(owner);
        click(owner, "Delete role");
        assertTrue(plugin.manager().group("default").isPresent());
        assertTrue(drain(owner).contains("Not allowed"));
    }

    @Test
    void giveAndRemoveByCommand() throws Exception {
        run("roles create guests");
        PlayerMock steve = join("Steve", false);
        assertTrue(run("roles give Steve guests").contains("Steve now has the role guests"));
        assertTrue(steve.hasPermission("group.guests"));
        assertTrue(run("roles remove Steve guests").contains("no longer has the role guests"));
        assertFalse(steve.hasPermission("group.guests"));
        assertTrue(run("roles give Nobody guests").contains("No player called Nobody"));
    }

    /** Reads a role's own prefix text the way the panel does. */
    private static final class RoleSupportView {
        static String prefix(Group g) {
            return g.nodes().stream().filter(PermNode::isPrefix).map(PermNode::chatText).findFirst().orElse("");
        }
    }

    @Test
    void aDelegateCanOnlyAllowPermissionsTheyHold() throws Exception {
        run("roles create builders");
        PlayerMock editor = joinDelegate("Editor", "demo.alpha");
        editor.performCommand("roles edit builders");
        settle();
        click(editor, "Permissions");
        click(editor, "demo");
        click(editor, "demo.alpha");
        assertTrue(node("builders", "demo.alpha").orElseThrow().value(), "held permission can be allowed");
        click(editor, "demo.beta");
        assertTrue(node("builders", "demo.beta").isEmpty(), "a permission the editor lacks is refused");
        assertTrue(drain(editor).contains("don't have it yourself"));
    }

    @Test
    void denyingIsNeverBlockedAndUnsettingNeedsThePermissionToo() throws Exception {
        run("roles create builders");
        run("perms group builders permission set demo.beta true");
        PlayerMock editor = joinDelegate("Editor");
        editor.performCommand("roles edit builders");
        settle();
        click(editor, "Permissions");
        click(editor, "demo");
        click(editor, "demo.beta"); // allowed -> denied
        assertFalse(node("builders", "demo.beta").orElseThrow().value());
        click(editor, "demo.beta"); // denied -> unset would allow it again, and the editor does not hold it
        assertFalse(node("builders", "demo.beta").orElseThrow().value(), "the denial stays");
        assertTrue(drain(editor).contains("take away the denial of demo.beta"));
    }

    @Test
    void anEditorWhoHoldsThePermissionMayTakeItsDenialAway() throws Exception {
        run("roles create builders");
        run("perms group builders permission set demo.beta false");
        PlayerMock editor = joinDelegate("Editor", "demo.beta");
        editor.performCommand("roles edit builders");
        settle();
        click(editor, "Permissions");
        click(editor, "demo");
        click(editor, "demo.beta"); // denied -> unset
        assertTrue(node("builders", "demo.beta").isEmpty());
    }

    @Test
    void anAdministratorMayAlwaysTakeADenialAway() throws Exception {
        run("roles create builders");
        run("perms group builders permission set demo.beta false");
        PlayerMock admin = join("Boss", true);
        admin.performCommand("roles edit builders");
        settle();
        click(admin, "Permissions");
        click(admin, "demo");
        click(admin, "demo.beta");
        assertTrue(node("builders", "demo.beta").isEmpty());
    }

    @Test
    void permissionSystemNodesAndWildcardsNeedTheAdminPermission() throws Exception {
        assertTrue(RoleGuard.sensitive("*"));
        assertTrue(RoleGuard.sensitive("nexusperms.command.group"));
        assertFalse(RoleGuard.sensitive("demo.alpha"));
        run("roles create builders");
        PlayerMock editor = joinDelegate("Editor", "demo.*");
        editor.performCommand("roles edit builders");
        settle();
        click(editor, "Permissions");
        click(editor, "demo");
        click(editor, "Everything of demo");
        assertTrue(node("builders", "demo.*").orElseThrow().value(), "holding demo.* allows demo.*");
        PlayerMock owner = join("Owner", true);
        assertNull(plugin.roleGuard().check(owner, PermNode.of("*", true)), "administrators are not limited");
        assertEquals(RoleGuard.Reason.SENSITIVE, plugin.roleGuard().check(editor, PermNode.of("nexusperms.command.group", true)));
    }

    @Test
    void aTemplateWithPermissionsTheEditorLacksIsNotCreated() throws Exception {
        PlayerMock editor = joinDelegate("Editor");
        editor.performCommand("roles create bosses owner");
        settle();
        assertTrue(drain(editor).contains("contains permissions you can't hand out"));
        assertTrue(plugin.manager().group("bosses").isEmpty(), "nothing is created half-empty");
        editor.performCommand("roles create plain");
        settle();
        assertTrue(plugin.manager().group("plain").isPresent());
    }

    @Test
    void aDelegateCannotGiveThemselvesAStrongerRole() throws Exception {
        run("roles create strong owner");
        PlayerMock editor = joinDelegate("Editor");
        editor.performCommand("roles give Editor strong");
        settle();
        assertTrue(drain(editor).contains("can't hand out the role strong"));
        assertFalse(plugin.manager().user(editor.getUniqueId()).map(u -> u.nodes().stream().anyMatch(n -> n.isGroup() && n.groupName().equals("strong"))).orElse(false));
        run("roles give Editor strong"); // the console may
        assertTrue(plugin.manager().user(editor.getUniqueId()).orElseThrow().nodes().stream().anyMatch(n -> n.isGroup() && n.groupName().equals("strong")));
    }

    @Test
    void theGuardCanBeTurnedOff() throws Exception {
        plugin.settingsFile().set("roles.escalation-guard", false);
        PlayerMock editor = joinDelegate("Editor");
        assertNull(plugin.roleGuard().check(editor, PermNode.of("*", true)));
    }
}
