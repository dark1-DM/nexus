package dev.nexus.pluginmanager;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigCommandsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusPluginManager plugin;
    private Plugin shop;
    private Path shopFolder;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusPluginManager.class);
        shop = MockBukkit.createMockPlugin("Shop");
        shopFolder = shop.getDataFolder().toPath();
        Files.createDirectories(shopFolder);
        Files.writeString(shopFolder.resolve("config.yml"), "price: 5\n", StandardCharsets.UTF_8);
        Files.writeString(shopFolder.resolve("secret.properties"), "token=abc\n", StandardCharsets.UTF_8);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static String drain(ConsoleCommandSenderMock console) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = console.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    /** Runs a command and waits for the file work (async) and its report (next tick). */
    private String run(String command) throws Exception {
        ConsoleCommandSenderMock console = server.getConsoleSender();
        drain(console);
        server.dispatchCommand(console, command);
        return awaitOutput(console);
    }

    /** Ticks the scheduler until the async file work has reported back (output stops growing), at most about 5 seconds. */
    private String awaitOutput(ConsoleCommandSenderMock console) throws Exception {
        StringBuilder out = new StringBuilder();
        int quiet = 0;
        for (int i = 0; i < 250 && quiet < 5; i++) {
            server.getScheduler().performTicks(1);
            server.getScheduler().waitAsyncTasksFinished();
            String part = drain(console);
            out.append(part);
            quiet = part.isEmpty() && out.length() > 0 ? quiet + 1 : 0;
            if (part.isEmpty()) {
                Thread.sleep(20);
            }
        }
        return out.toString();
    }

    private String idFrom(String createOutput) {
        int start = createOutput.indexOf("Backup ") + 7;
        return createOutput.substring(start, createOutput.indexOf(' ', start));
    }

    @Test
    void configListsAndValidatesFiles() throws Exception {
        String list = run("pm config shop");
        assertTrue(list.contains("Shop - configuration files"), list);
        assertTrue(list.contains("config.yml") && list.contains("secret.properties"), list);
        assertTrue(list.contains("2 file(s)"), list);
        assertTrue(run("pm config shop validate").contains("0 problem(s)"));
        Files.writeString(shopFolder.resolve("broken.yml"), "a: [oops\n");
        String validate = run("pm config Shop validate");
        assertTrue(validate.contains("2 file(s), 1 problem(s)") || validate.contains("2 file(s), 1 problem"), validate);
        assertTrue(validate.contains("broken.yml"), validate);
        assertTrue(run("pm config Nope").contains("No plugin named Nope"));
        MockBukkit.createMockPlugin("Bare");
        assertTrue(run("pm config Bare").contains("no data folder") || run("pm config Bare").contains("No configuration files"));
    }

    @Test
    void backupRestoreRoundTripThroughCommands() throws Exception {
        String created = run("pm backup create shop before tuning");
        assertTrue(created.contains("created: 2 file(s)"), created);
        String id = idFrom(created);
        assertTrue(id.endsWith("-Shop"), id);
        assertTrue(Files.isRegularFile(plugin.getDataFolder().toPath().resolve("backups").resolve(id + ".zip")));

        String list = run("pm backup list");
        assertTrue(list.contains(id) && list.contains("before tuning") && list.contains("2 file(s)"), "LIST<<" + list + ">>");
        assertTrue(run("pm backup list shop").contains(id));
        assertTrue(run("pm backup list nexuscore").contains("No backups of NexusCore yet"));
        assertTrue(run("pm backup verify " + id).contains("is intact"));

        Files.writeString(shopFolder.resolve("config.yml"), "price: 999\n");
        String plan = run("pm backup restore " + id);
        assertTrue(plan.contains("would write 0 new and 1 changed"), plan);
        assertTrue(plan.contains("Warning: Shop is not a Nexus plugin"), plan);
        assertTrue(plan.contains("/pm backup restore " + id + " confirm"), plan);
        assertEquals("price: 999\n", Files.readString(shopFolder.resolve("config.yml")), "the plan changes nothing");

        String done = run("pm backup restore " + id + " confirm");
        assertTrue(done.contains("Restored 1 file(s)") && done.contains("saved as"), done);
        assertTrue(done.contains("Restart the server so Shop reads them"), done);
        assertEquals("price: 5\n", Files.readString(shopFolder.resolve("config.yml")));
        assertTrue(run("pm backup list").contains("automatic backup before restoring " + id));
        assertTrue(run("pm backup restore " + id).contains("Nothing to restore"));

        String ask = run("pm backup delete " + id);
        assertTrue(ask.contains("Run /pm backup delete " + id + " confirm"), ask);
        assertTrue(Files.isRegularFile(plugin.getDataFolder().toPath().resolve("backups").resolve(id + ".zip")));
        assertTrue(run("pm backup delete " + id + " confirm").contains("deleted"));
        assertFalse(Files.exists(plugin.getDataFolder().toPath().resolve("backups").resolve(id + ".zip")));
    }

    @Test
    void backupProblemsAreReportedNotThrown() throws Exception {
        assertTrue(run("pm backup create Nope").contains("No plugin named Nope"));
        MockBukkit.createMockPlugin("Empty");
        assertTrue(run("pm backup create Empty").contains("no configuration files"));
        String bad = run("pm backup verify ../etc");
        assertTrue(bad.contains("not a valid backup id"), "BAD<<" + bad + ">>");
        assertTrue(run("pm backup restore missing").contains("no backup called missing"));
        assertTrue(run("pm backup").contains("Usage"));
        assertTrue(run("pm backup list").contains("No backups yet"));
    }

    @Test
    void backupOfAllNexusPluginsAndRestoreOfANexusPlugin() throws Exception {
        Files.createDirectories(core.getDataFolder().toPath());
        Files.writeString(core.getDataFolder().toPath().resolve("extra.yml"), "a: 1\n");
        String all = run("pm backup create nexus");
        assertTrue(all.contains("Backed up"), all);
        String list = run("pm backup list nexuscore");
        assertTrue(list.contains("NexusCore"), "L<<" + list + ">>");
        String id = list.lines().filter(l -> l.startsWith("- ") && l.contains("NexusCore")).findFirst().orElseThrow().replaceAll("^.*?- (\\S+) .*$", "$1");
        Files.writeString(core.getDataFolder().toPath().resolve("extra.yml"), "a: 2\n");
        String done = run("pm backup restore " + id + " confirm");
        assertTrue(done.contains("Restored"), done);
        assertTrue(done.contains("/pm reload core") || done.contains("/pm reload <module>"), done);
        assertFalse(done.contains("Warning"), "Nexus plugins reload; no third-party warning");
        assertEquals("a: 1\n", Files.readString(core.getDataFolder().toPath().resolve("extra.yml")));
    }

    @Test
    void destructiveActionsNeedTheirOwnPermissions() throws Exception {
        String id = idFrom(run("pm backup create shop"));
        PlayerMock p = server.addPlayer("Helper");
        p.addAttachment(plugin, "pluginmanager.use", true);
        p.addAttachment(plugin, "pluginmanager.backup", true);
        p.performCommand("pm backup delete " + id + " confirm");
        p.performCommand("pm backup restore " + id + " confirm");
        assertTrue(plugin.backups().find(id).isPresent(), "delete was refused");
        p.performCommand("pm backup verify " + id);
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 100 && !out.toString().contains("is intact"); i++) {
            server.getScheduler().performTicks(1);
            server.getScheduler().waitAsyncTasksFinished();
            Component c;
            while ((c = p.nextComponentMessage()) != null) {
                out.append(TextFormatter.plain(c)).append('\n');
            }
            Thread.sleep(20);
        }
        assertTrue(out.toString().contains("don't have permission"), out.toString());
        assertTrue(out.toString().contains("is intact"), out.toString());
    }

    @Test
    void actionsAreWrittenToTheAuditLog() throws Exception {
        String id = idFrom(run("pm backup create shop"));
        run("pm backup restore " + id + " confirm");
        run("pm backup delete " + id + " confirm");
        assertTrue(core.database().awaitQueued(5000));
        var entries = core.audit().recent(20, null).join();
        assertTrue(entries.stream().anyMatch(e -> e.action().equals("pluginmanager.backup.create")), entries.toString());
        assertTrue(entries.stream().anyMatch(e -> e.action().equals("pluginmanager.backup.delete")), entries.toString());
    }

    // ---- reload ----

    @Test
    void reloadOnlyTouchesNexusPlugins() throws Exception {
        assertTrue(run("pm reload").contains("reloaded"));
        String nexus = run("pm reload nexus");
        assertTrue(nexus.contains("Reloaded Nexus plugins:") && nexus.contains("pluginmanager"), nexus);
        assertTrue(run("pm reload pluginmanager").contains("Reloaded NexusPluginManager"));
        assertTrue(run("pm reload NexusPluginManager").contains("Reloaded NexusPluginManager"));
        String third = run("pm reload Shop");
        assertTrue(third.contains("Third-party plugins are never reloaded"), third);
        assertTrue(shop.isEnabled(), "the third-party plugin was left alone");
        assertTrue(run("pm reload Nope").contains("No plugin named Nope"));
        assertTrue(run("pm reload NexusMenus").contains("Reloaded NexusMenus"), "NexusMenus registers a module");
    }
}
