package dev.nexus.permissions;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.permissions.model.Group;
import dev.nexus.permissions.model.PermNode;
import dev.nexus.permissions.roles.RoleGuard;
import net.kyori.adventure.text.Component;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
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
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The same escalation rules as the roles panel, applied to {@code /perms} and its editor: allowing needs the permission,
 * denying is free, removing a denial counts as allowing, handing out a group needs everything it allows, and weights
 * stay under the editor's own strongest group. Command and menu must give the same answer.
 */
class PermsGuardTest {

    private ServerMock server;
    private NexusCore core;
    private NexusPermissions plugin;
    private ConsoleCommandSenderMock console;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        server.addSimpleWorld("nether");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusPermissions.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        console = (ConsoleCommandSenderMock) server.getConsoleSender();
        for (String node : List.of("demo.alpha", "demo.beta", "demo.gamma")) {
            server.getPluginManager().addPermission(new org.bukkit.permissions.Permission(node, "The " + node + " permission"));
        }
        plugin.manager().refreshKnown();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        for (int i = 0; i < 16; i++) {
            assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(1);
        }
    }

    private void run(String command) throws Exception {
        server.dispatchCommand(console, command);
        settle();
    }

    private String say(PlayerMock p, String command) throws Exception {
        drain(p);
        p.performCommand(command);
        settle();
        return drain(p);
    }

    private String drain(PlayerMock p) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = p.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    /** Someone who may use {@code /perms} and the editor but is not an administrator. */
    private PlayerMock editor(String name, String... extra) throws Exception {
        PlayerMock p = server.addPlayer(name);
        settle();
        for (String node : List.of("nexusperms.command.use", "nexusperms.command.view", "nexusperms.command.group",
                "nexusperms.command.user", "nexusperms.command.editor", "nexusperms.command.promote", "nexusperms.command.import")) {
            p.addAttachment(plugin, node, true);
        }
        for (String node : extra) {
            p.addAttachment(plugin, node, true);
        }
        drain(p);
        return p;
    }

    private PlayerMock admin(String name) throws Exception {
        PlayerMock p = editor(name);
        p.addAttachment(plugin, "nexusperms.admin", true);
        return p;
    }

    private Optional<PermNode> node(String group, String key) {
        return plugin.manager().group(group).orElseThrow().nodes().stream().filter(n -> n.key().equals(key)).findFirst();
    }

    private boolean member(PlayerMock p, String group) {
        return plugin.manager().user(p.getUniqueId()).orElseThrow().nodes().stream()
                .anyMatch(n -> n.isGroup() && n.groupName().equals(group));
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null
                ? "" : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private void click(PlayerMock p, String itemName) throws Exception {
        Inventory inv = p.getOpenInventory().getTopInventory();
        int slot = -1;
        for (int i = 0; i < inv.getSize() && slot < 0; i++) {
            if (name(inv.getItem(i)).contains(itemName)) {
                slot = i;
            }
        }
        assertTrue(slot >= 0, "a button named '" + itemName + "' exists");
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, slot);
        settle();
    }

    private void openGroupInEditor(PlayerMock p, String group) throws Exception {
        p.performCommand("perms editor");
        settle();
        click(p, group);
        drain(p);
    }

    // ---- permissions by command ----

    @Test
    void anEditorCanOnlyAllowWhatTheyHold() throws Exception {
        run("perms creategroup builders");
        PlayerMock e = editor("Editor", "demo.alpha");
        say(e, "perms group builders permission set demo.alpha");
        assertTrue(node("builders", "demo.alpha").orElseThrow().value());
        String reply = say(e, "perms group builders permission set demo.beta");
        assertTrue(reply.contains("don't have it yourself"), reply);
        assertTrue(node("builders", "demo.beta").isEmpty());
        say(e, "perms group builders permission settemp demo.beta true 1h");
        assertTrue(node("builders", "demo.beta").isEmpty(), "a temporary allow is an allow too");
        say(e, "perms user Editor permission set demo.beta");
        assertTrue(plugin.manager().user(e.getUniqueId()).orElseThrow().nodes().stream().noneMatch(n -> n.key().equals("demo.beta")),
                "nor can they give it to themselves");
    }

    @Test
    void denyingIsAlwaysAllowed() throws Exception {
        run("perms creategroup builders");
        PlayerMock e = editor("Editor");
        say(e, "perms group builders permission set demo.beta false");
        assertFalse(node("builders", "demo.beta").orElseThrow().value());
    }

    @Test
    void wildcardsFollowWhatTheEditorHolds() throws Exception {
        run("perms creategroup builders");
        PlayerMock e = editor("Editor", "demo.*");
        say(e, "perms group builders permission set demo.*");
        assertTrue(node("builders", "demo.*").orElseThrow().value(), "holding demo.* allows demo.*");
        String all = say(e, "perms group builders permission set *");
        assertTrue(all.contains("controls permissions themselves"), all);
        String own = say(e, "perms group builders permission set nexusperms.command.group");
        assertTrue(own.contains("controls permissions themselves"), own);
        assertTrue(node("builders", "*").isEmpty() && node("builders", "nexusperms.command.group").isEmpty());
    }

    @Test
    void takingADenialAwayCountsAsAllowing() throws Exception {
        run("perms creategroup builders");
        run("perms group builders permission set demo.beta false");
        PlayerMock plain = editor("Plain");
        String reply = say(plain, "perms group builders permission unset demo.beta");
        assertTrue(reply.contains("take away the denial of demo.beta"), reply);
        assertFalse(node("builders", "demo.beta").orElseThrow().value());
        PlayerMock holder = editor("Holder", "demo.beta");
        say(holder, "perms group builders permission unset demo.beta");
        assertTrue(node("builders", "demo.beta").isEmpty());
    }

    @Test
    void removingAnAllowIsFree() throws Exception {
        run("perms creategroup builders");
        run("perms group builders permission set demo.beta true");
        PlayerMock e = editor("Editor");
        say(e, "perms group builders permission unset demo.beta");
        assertTrue(node("builders", "demo.beta").isEmpty());
    }

    // ---- taking groups away ----

    @Test
    void aGroupThatDeniesSomethingCannotBeRemovedOrDeletedWithoutHoldingIt() throws Exception {
        run("perms creategroup locked");
        run("perms group locked permission set demo.beta false");
        run("perms creategroup builders");
        run("perms group builders parent add locked");
        PlayerMock plain = editor("Plain", "demo.alpha");
        String removed = say(plain, "perms group builders parent remove locked");
        assertTrue(removed.contains("can't take away or delete the role locked"), removed);
        assertTrue(removed.contains("demo.beta"), "the denied permission is named: " + removed);
        assertTrue(plugin.manager().group("builders").orElseThrow().nodes().stream().anyMatch(PermNode::isGroup));
        say(plain, "perms deletegroup locked confirm");
        assertTrue(plugin.manager().group("locked").isPresent(), "the group was not deleted");
        // The editor and the roles panel share this check.
        assertFalse(dev.nexus.permissions.menu.RoleSupport.mayChange(plugin, plain, PermNode.parent("locked"), true));
        assertFalse(dev.nexus.permissions.menu.RoleSupport.mayDrop(plugin, plain, "locked"));

        PlayerMock holder = editor("Holder", "demo.beta");
        say(holder, "perms group builders parent remove locked");
        assertTrue(plugin.manager().group("builders").orElseThrow().nodes().stream().noneMatch(PermNode::isGroup));
        say(holder, "perms deletegroup locked confirm");
        assertTrue(plugin.manager().group("locked").isEmpty());
    }

    @Test
    void replacingOrLeavingADenyingGroupIsGuardedToo() throws Exception {
        run("perms creategroup locked");
        run("perms group locked permission set demo.beta false");
        run("perms creategroup plain");
        run("perms createtrack ladder");
        run("perms track ladder append locked");
        run("perms track ladder append plain");
        PlayerMock target = server.addPlayer("Target");
        settle();
        run("perms user Target parent add locked");
        PlayerMock mod = editor("Mod", "nexusperms.command.roles");
        for (String command : List.of("perms user Target parent set plain", "perms promote Target ladder",
                "perms demote Target ladder", "roles remove Target locked")) {
            String reply = say(mod, command);
            assertTrue(reply.contains("can't take away or delete the role locked"), command + ": " + reply);
            assertTrue(hasParent(target, "locked"), command);
        }
        run("perms user Target parent set plain");
        assertFalse(hasParent(target, "locked"), "the console is not limited");
    }

    private boolean hasParent(PlayerMock p, String group) {
        return plugin.manager().user(p.getUniqueId()).orElseThrow().nodes().stream()
                .anyMatch(n -> n.isGroup() && n.groupName().equals(group));
    }

    @Test
    void denialsInheritedFromAnotherGroupCountToo() throws Exception {
        run("perms creategroup base");
        run("perms group base permission set demo.beta false");
        run("perms creategroup middle");
        run("perms group middle parent add base");
        PlayerMock plain = editor("Plain");
        assertFalse(dev.nexus.permissions.menu.RoleSupport.mayDrop(plugin, plain, "middle"));
    }

    @Test
    void aGroupThatDeniesNothingCanBeDeletedAndAdministratorsAreNotLimited() throws Exception {
        run("perms creategroup plain");
        run("perms group plain permission set demo.alpha true");
        PlayerMock e = editor("Editor");
        say(e, "perms deletegroup plain confirm");
        assertTrue(plugin.manager().group("plain").isEmpty());
        run("perms creategroup locked");
        run("perms group locked permission set demo.beta false");
        PlayerMock boss = admin("Boss");
        say(boss, "perms deletegroup locked confirm");
        assertTrue(plugin.manager().group("locked").isEmpty());
    }

    // ---- handing out groups ----

    @Test
    void aStrongerGroupCannotBeGivenByCommandOrInherited() throws Exception {
        run("perms creategroup strong");
        run("perms group strong permission set demo.beta true");
        run("perms creategroup weak");
        run("perms creategroup middle");
        run("perms group middle parent add strong");
        PlayerMock e = editor("Editor", "demo.alpha");
        assertTrue(say(e, "perms user Editor parent add strong").contains("can't hand out the role strong"));
        say(e, "perms user Editor parent addtemp strong 1h");
        say(e, "perms user Editor parent set strong");
        assertFalse(member(e, "strong"));
        String viaMiddle = say(e, "perms user Editor parent add middle");
        assertTrue(viaMiddle.contains("demo.beta"), "the inherited permission is named: " + viaMiddle);
        assertFalse(member(e, "middle"));
        say(e, "perms group weak parent add strong");
        assertTrue(plugin.manager().group("weak").orElseThrow().nodes().stream().noneMatch(PermNode::isGroup));
        say(e, "perms user Editor parent add weak");
        assertTrue(member(e, "weak"), "a group with nothing the editor lacks can be given");
    }

    @Test
    void aGroupAllowingSomethingInAnotherWorldIsStillRefused() throws Exception {
        run("perms creategroup nether-only");
        run("perms group nether-only permission set demo.gamma true world=nether");
        PlayerMock e = editor("Editor");
        assertTrue(say(e, "perms user Editor parent add nether-only").contains("demo.gamma"));
        assertFalse(member(e, "nether-only"));
    }

    @Test
    void promotingDoesNotHandOutAStrongerGroup() throws Exception {
        run("perms creategroup member");
        run("perms creategroup boss");
        run("perms group boss permission set demo.beta true");
        run("perms createtrack ladder");
        run("perms track ladder append member");
        run("perms track ladder append boss");
        PlayerMock e = editor("Editor");
        PlayerMock target = server.addPlayer("Target");
        settle();
        say(e, "perms promote Target ladder");
        assertTrue(member(target, "member"), "the first step is harmless");
        String reply = say(e, "perms promote Target ladder");
        assertTrue(reply.contains("can't hand out the role boss"), reply);
        assertFalse(member(target, "boss"));
        say(e, "perms demote Target ladder");
        assertFalse(member(target, "member"), "demoting is not limited");
    }

    // ---- weights ----

    @Test
    void weightsStayUnderTheEditorsStrongestGroup() throws Exception {
        run("perms creategroup staff 50");
        run("perms creategroup boss 500");
        run("perms creategroup junior 10");
        PlayerMock e = editor("Editor");
        run("perms user Editor parent add staff");
        String over = say(e, "perms creategroup tall 51");
        assertTrue(over.contains("can't use the weight 51"), over);
        assertTrue(plugin.manager().group("tall").isEmpty());
        say(e, "perms creategroup ok 50");
        assertTrue(plugin.manager().group("ok").isPresent());
        say(e, "perms group junior setweight 51");
        assertEquals(10, plugin.manager().group("junior").orElseThrow().weight());
        say(e, "perms group junior setweight 40");
        assertEquals(40, plugin.manager().group("junior").orElseThrow().weight());
        say(e, "perms group boss setweight 1");
        assertEquals(500, plugin.manager().group("boss").orElseThrow().weight(), "a group above the editor can't be moved down either");
    }

    // ---- who is not limited ----

    @Test
    void administratorsOperatorsAndTheConsoleAreNotLimited() throws Exception {
        run("perms creategroup builders");
        PlayerMock boss = admin("Boss");
        say(boss, "perms group builders permission set *");
        say(boss, "perms group builders setweight 9000");
        assertTrue(node("builders", "*").orElseThrow().value());
        assertEquals(9000, plugin.manager().group("builders").orElseThrow().weight());
        PlayerMock op = editor("Op");
        op.setOp(true);
        say(op, "perms group builders permission set demo.beta");
        assertTrue(node("builders", "demo.beta").isPresent());
        run("perms group builders permission set demo.gamma");
        assertTrue(node("builders", "demo.gamma").isPresent());
    }

    @Test
    void theGuardSwitchStillTurnsEverythingOff() throws Exception {
        plugin.settingsFile().set("roles.escalation-guard", false);
        run("perms creategroup builders");
        PlayerMock e = editor("Editor");
        say(e, "perms group builders permission set *");
        say(e, "perms group builders setweight 9000");
        assertTrue(node("builders", "*").isPresent());
        assertEquals(9000, plugin.manager().group("builders").orElseThrow().weight());
    }

    @Test
    void anImportNeedsAnAdministrator() throws Exception {
        PlayerMock e = editor("Editor");
        String reply = say(e, "perms import whatever.json confirm");
        assertFalse(reply.isBlank());
        assertFalse(reply.toLowerCase().contains("whatever"), "refused before looking for the file: " + reply);
    }

    // ---- the editor menu gives the same answers ----

    @Test
    void theEditorFlipRefusesToAllowWhatTheEditorLacks() throws Exception {
        run("perms creategroup builders");
        run("perms group builders permission set demo.beta false");
        PlayerMock e = editor("Editor");
        openGroupInEditor(e, "builders");
        click(e, "demo.beta");
        assertFalse(node("builders", "demo.beta").orElseThrow().value(), "flipping a denial to an allow is an allow");
        assertTrue(drain(e).contains("don't have it yourself"));
        PlayerMock holder = editor("Holder", "demo.beta");
        openGroupInEditor(holder, "builders");
        click(holder, "demo.beta");
        assertTrue(node("builders", "demo.beta").orElseThrow().value());
        click(holder, "demo.beta"); // and back to a denial, which anyone may do
        assertFalse(node("builders", "demo.beta").orElseThrow().value());
    }

    @Test
    void theEditorPromptsAreGuardedLikeTheCommands() throws Exception {
        run("perms creategroup builders");
        run("perms creategroup strong");
        run("perms group strong permission set demo.beta true");
        PlayerMock e = editor("Editor", "demo.alpha");
        openGroupInEditor(e, "builders");
        click(e, "Add permission");
        assertTrue(core.chatInput().submit(e, "demo.beta"));
        settle();
        assertTrue(node("builders", "demo.beta").isEmpty());
        assertTrue(drain(e).contains("don't have it yourself"));
        openGroupInEditor(e, "builders");
        click(e, "Add permission");
        assertTrue(core.chatInput().submit(e, "demo.alpha"));
        settle();
        assertTrue(node("builders", "demo.alpha").orElseThrow().value());
        openGroupInEditor(e, "builders");
        click(e, "Inherit a group");
        assertTrue(core.chatInput().submit(e, "strong"));
        settle();
        assertTrue(plugin.manager().group("builders").orElseThrow().nodes().stream().noneMatch(PermNode::isGroup));
        assertTrue(drain(e).contains("can't hand out the role strong"));
    }

    @Test
    void theEditorWeightPromptFollowsTheCommandRule() throws Exception {
        run("perms creategroup staff 50");
        run("perms creategroup junior 10");
        PlayerMock e = editor("Editor");
        run("perms user Editor parent add staff");
        openGroupInEditor(e, "junior");
        click(e, "Weight:");
        assertTrue(core.chatInput().submit(e, "51"));
        settle();
        assertEquals(10, plugin.manager().group("junior").orElseThrow().weight());
        assertTrue(drain(e).contains("can't use the weight 51"));
        openGroupInEditor(e, "junior");
        click(e, "Weight:");
        assertTrue(core.chatInput().submit(e, "50"));
        settle();
        assertEquals(50, plugin.manager().group("junior").orElseThrow().weight());
    }

    @Test
    void theRolesPanelWeightPromptUsesTheSameRule() throws Exception {
        run("perms creategroup staff 50");
        run("roles create junior");
        PlayerMock e = editor("Editor", "nexusperms.command.roles");
        run("perms user Editor parent add staff");
        e.performCommand("roles edit junior");
        settle();
        click(e, "Weight");
        assertTrue(core.chatInput().submit(e, "51"));
        settle();
        assertEquals(0, plugin.manager().group("junior").orElseThrow().weight());
        assertTrue(drain(e).contains("can't use the weight 51"));
    }
}
