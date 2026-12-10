package dev.nexus.pluginmanager;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import org.bukkit.command.Command;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusPluginManagerTest {

    private ServerMock server;
    private NexusCore core;
    private NexusPluginManager plugin;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        plugin = MockBukkit.load(NexusPluginManager.class);
        settle();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        for (int i = 0; i < 3; i++) {
            assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(1);
            Thread.sleep(20);
        }
    }

    private static String drain(ConsoleCommandSenderMock console) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = console.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private static String drain(PlayerMock player) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = player.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private String run(String command) {
        ConsoleCommandSenderMock console = server.getConsoleSender();
        drain(console);
        server.dispatchCommand(console, command);
        return drain(console);
    }

    @Test
    void snapshotListsLoadedPluginsWithRealMetadata() {
        ServerSnapshot snapshot = plugin.snapshot();
        PluginInfo core = snapshot.exact("NexusCore").orElseThrow();
        assertTrue(core.nexus() && core.enabled());
        assertTrue(core.mainClass().startsWith("dev.nexus.core"));
        assertFalse(core.version().isBlank());
        PluginInfo self = snapshot.exact("NexusPluginManager").orElseThrow();
        assertEquals(List.of("NexusCore", "NexusMenus"), self.hardDepends());
        assertTrue(self.softDepends().contains("LuckPerms") && self.softDepends().contains("Essentials"));
        assertTrue(self.commands().contains("pm"), self.commands().toString());
        assertTrue(self.permissions().contains("pluginmanager.admin"), self.permissions().toString());
        assertTrue(snapshot.exact("nexusmenus").isPresent(), "lookup ignores case");
        assertTrue(snapshot.plugins().stream().noneMatch(p -> p.loadIndex() < 0));
    }

    @Test
    void thirdPartyPluginsAreNotCountedAsNexus() {
        Plugin fake = MockBukkit.createMockPlugin("Fake");
        PluginInfo info = plugin.snapshot().exact(fake.getName()).orElseThrow();
        assertFalse(info.nexus());
        String out = run("pm plugins thirdparty");
        assertTrue(out.contains("Fake") && !out.contains("NexusCore"), out);
        String nexus = run("pm plugins nexus");
        assertTrue(nexus.contains("NexusCore") && !nexus.contains("Fake"), nexus);
    }

    @Test
    void summaryAndHelpWorkFromTheConsole() {
        String summary = run("pm");
        assertTrue(summary.contains("server summary"), summary);
        assertTrue(summary.contains("Plugins loaded:") && summary.contains("Nexus"), summary);
        assertTrue(summary.contains("Dependency problems: none"), summary);
        String help = run("pm help");
        assertTrue(help.contains("NexusPluginManager - commands") && help.contains("/pm plugins [filter] [page]"), help);
        assertTrue(help.contains("/pm info <plugin>") && help.contains("/pm dependencies"), help);
    }

    @Test
    void aliasesReachTheSameCommand() {
        for (String alias : List.of("npm", "pluginmanager")) {
            assertTrue(run(alias + " plugins nexus").contains("NexusCore"), alias);
        }
    }

    @Test
    void pluginListPagesAndSortsByName() {
        for (int i = 0; i < 14; i++) {
            MockBukkit.createMockPlugin("Filler" + (char) ('A' + i));
        }
        String first = run("pm plugins filler");
        assertTrue(first.contains("page 1/2") && first.contains("FillerA") && !first.contains("FillerN"), first);
        String second = run("pm plugins filler 2");
        assertTrue(second.contains("page 2/2") && second.contains("FillerN") && !second.contains("FillerA"), second);
        String beyond = run("pm plugins filler 9");
        assertTrue(beyond.contains("page 2/2"), "page is clamped: " + beyond);
        String none = run("pm plugins zzzzqq");
        assertTrue(none.contains("No plugins match"), none);
        assertTrue(run("pm plugins 2").contains("page 2/"), "a lone number is a page");
    }

    @Test
    void infoShowsDetailsDependenciesAndCommands() {
        String out = run("pm info NexusCore");
        assertTrue(out.contains("NexusCore") && out.contains("enabled") && out.contains("Source: Nexus"), out);
        assertTrue(out.contains("Required by:") && out.contains("NexusMenus"), out);
        assertTrue(out.contains("Commands (") && out.contains("Declared permissions ("), out);
        String abbreviated = run("pm info nexuspl");
        assertTrue(abbreviated.contains("NexusPluginManager") && abbreviated.contains("Requires: NexusCore, NexusMenus"), abbreviated);
        assertTrue(abbreviated.contains("Optional:") && abbreviated.contains("LuckPerms"), abbreviated);
        assertTrue(run("pm info Nope").contains("No plugin named Nope"));
        String ambiguous = run("pm info nexus");
        assertTrue(ambiguous.contains("matches several plugins"), ambiguous);
    }

    @Test
    void dependenciesReportsCleanServerAndNotes() {
        String out = run("pm dependencies");
        assertTrue(out.contains("0 problem(s)") && out.contains("No dependency problems found"), out);
        assertTrue(out.contains("/pm dependencies notes"), "soft dependencies of this plugin are missing in the test: " + out);
        String notes = run("pm dependencies notes");
        assertTrue(notes.contains("optional dependency LuckPerms is not installed"), notes);
        String one = run("pm deps NexusMenus");
        assertTrue(one.contains("dependencies") && one.contains("Required by:") && one.contains("NexusPluginManager"), one);
    }

    @Test
    void permissionsAreEnforced() throws Exception {
        PlayerMock player = server.addPlayer("Plain");
        settle();
        drain(player);
        player.performCommand("pm plugins");
        String denied = drain(player);
        assertFalse(denied.contains("NexusCore"), denied);
        PlayerMock op = server.addPlayer("Boss");
        op.setOp(true);
        settle();
        drain(op);
        op.performCommand("pm info NexusCore");
        assertTrue(drain(op).contains("NexusCore"));
        PlayerMock partial = server.addPlayer("Partial");
        partial.addAttachment(plugin, "pluginmanager.use", true);
        partial.addAttachment(plugin, "pluginmanager.plugins", true);
        settle();
        drain(partial);
        partial.performCommand("pm plugins nexus");
        assertTrue(drain(partial).contains("NexusCore"));
        partial.performCommand("pm info NexusCore");
        assertFalse(drain(partial).contains("Source:"), "info needs its own permission");
    }

    @Test
    void tabCompletionOffersSubcommandsPluginsAndFilters() {
        Command pm = server.getCommandMap().getCommand("pm");
        assertNotNull(pm);
        PlayerMock op = server.addPlayer("Tab");
        op.setOp(true);
        List<String> subs = pm.tabComplete(op, "pm", new String[]{""});
        assertTrue(subs.containsAll(List.of("plugins", "info", "dependencies", "reload")), subs.toString());
        assertEquals(List.of("NexusCore"), pm.tabComplete(op, "pm", new String[]{"info", "nexusc"}));
        assertEquals(List.of("thirdparty"), pm.tabComplete(op, "pm", new String[]{"plugins", "th"}));
        assertTrue(pm.tabComplete(op, "pm", new String[]{"deps", "no"}).contains("notes"));
    }

    @Test
    void reloadRereadsConfigAndIsAudited() throws Exception {
        String out = run("pm reload");
        assertTrue(out.contains("reloaded"), out);
        settle();
        assertTrue(core.modules().all().stream().anyMatch(m -> m.id().equals("pluginmanager")));
        assertTrue(core.modules().reload(core.modules().all().stream()
                .filter(m -> m.id().equals("pluginmanager")).findFirst().orElseThrow()));
    }

    @Test
    void integrationsListsLevelsDetailsAndOverlaps() {
        MockBukkit.createMockPlugin("LuckPerms", "5.5.71");
        MockBukkit.createMockPlugin("Quests", "3.16.1");
        String out = run("pm integrations");
        assertTrue(out.contains("Third-party plugins: 2 of"), out);
        assertTrue(out.contains("LuckPerms 5.5.71") && out.contains("Quests 3.16.1"), out);
        assertTrue(out.contains("not installed Vault"), out);
        assertTrue(out.contains("No command, permission or economy overlaps found."), out);
        String quests = run("pm integrations Quests");
        assertTrue(quests.contains("Quests") && quests.contains("Detected"), quests);
        assertTrue(quests.contains("No adapter exists for this plugin yet"), quests);
        assertTrue(quests.contains("read from the plugin's own plugin.yml"), quests);
        String lp = run("pm integrations luckperms");
        assertTrue(lp.contains("FAIL") && lp.contains("API registered with the server"), lp);
        assertFalse(lp.contains("Fully tested"), "nothing is fully tested without a recorded run: " + lp);
        String vault = run("pm integrations Vault");
        assertTrue(vault.contains("expected name, not yet confirmed"), vault);
        assertTrue(run("pm integrations Nope").contains("No known plugin called Nope"));
    }

    @Test
    void integrationsOverlapSectionShowsCompetingPermissionSystems() {
        MockBukkit.createMockPlugin("LuckPerms");
        MockBukkit.createMockPlugin("NexusPermissions");
        String out = run("pm integrations");
        assertTrue(out.contains("Overlaps between plugins: 1"), out);
        assertTrue(out.contains("More than one permission system is active: LuckPerms, NexusPermissions"), out);
        assertTrue(out.contains("LuckPerms is the permission authority"), out);
    }
}
