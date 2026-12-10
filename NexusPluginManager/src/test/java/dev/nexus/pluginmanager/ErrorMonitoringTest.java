package dev.nexus.pluginmanager;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.pluginmanager.errors.Attribution;
import dev.nexus.pluginmanager.errors.Attributor;
import dev.nexus.pluginmanager.errors.ErrorCollector;
import dev.nexus.pluginmanager.errors.ErrorGroup;
import dev.nexus.pluginmanager.errors.ErrorRepository;
import dev.nexus.pluginmanager.errors.Log4jCapture;
import net.kyori.adventure.text.Component;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.config.Configurator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ErrorMonitoringTest {

    private ServerMock server;
    private NexusCore core;
    private NexusPluginManager plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusPluginManager.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static PluginInfo info(String name, String mainClass) {
        return new PluginInfo(name, "1", true, false, mainClass, "", "", "", List.of(), List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), 0);
    }

    private static Attributor attributor() {
        return new Attributor(List.of(
                info("Multiverse-Core", "org.mvplugins.multiverse.core.MultiverseCore"),
                info("Multiverse-Portals", "org.mvplugins.multiverse.portals.MultiversePortals"),
                info("LuckPerms", "me.lucko.luckperms.bukkit.loader.BukkitLoaderPlugin"),
                info("Shop", "com.example.shop.ShopPlugin"),
                info("Plain", "PlainMain")));
    }

    private static Throwable thrownIn(String className) {
        Throwable t = new IllegalStateException("bad");
        t.setStackTrace(new StackTraceElement[]{
                new StackTraceElement("java.util.HashMap", "get", "HashMap.java", 1),
                new StackTraceElement(className, "run", "X.java", 10),
                new StackTraceElement("org.bukkit.craftbukkit.Main", "main", "Main.java", 1)});
        return t;
    }

    // ---- attribution ----

    @Test
    void stackFramesAreMatchedToPluginPackagesAndSharedPrefixesAreExtended() {
        Attributor a = attributor();
        Attribution core = a.attribute(null, "x", thrownIn("org.mvplugins.multiverse.core.world.WorldManager"));
        assertEquals("Multiverse-Core", core.plugin());
        assertEquals(Attribution.Method.STACK_TRACE, core.method());
        assertEquals("Multiverse-Portals", a.attribute(null, "x", thrownIn("org.mvplugins.multiverse.portals.Thing")).plugin());
        assertEquals("LuckPerms", a.attribute(null, "x", thrownIn("me.lucko.luckperms.common.Foo")).plugin());
        assertEquals("Shop", a.attribute(null, "x", thrownIn("com.example.shop.sub.Deep")).plugin());
        assertEquals(Attribution.NONE, a.attribute(null, "plain text", thrownIn("com.unrelated.Thing")));
        assertEquals(Attribution.NONE, a.attribute(null, "no throwable", null));
    }

    @Test
    void aCauseInsideThePluginIsFoundWhenTheOuterExceptionIsNot() {
        Throwable outer = new RuntimeException("wrapper", thrownIn("com.example.shop.Task"));
        outer.setStackTrace(new StackTraceElement[]{new StackTraceElement("java.lang.Thread", "run", "Thread.java", 1)});
        assertEquals("Shop", attributor().attribute(null, "x", outer).plugin());
    }

    @Test
    void loggerNamesPrefixesAndServerMessagesAreUsedWhenThereIsNoStack() {
        Attributor a = attributor();
        assertEquals(new Attribution("Shop", Attribution.Method.LOGGER), a.attribute("shop", "oops", null));
        assertEquals(new Attribution("Shop", Attribution.Method.LOGGER), a.attribute("com.example.shop.ShopPlugin", "oops", null));
        assertEquals(new Attribution("LuckPerms", Attribution.Method.LOGGER), a.attribute(null, "[LuckPerms] storage failed", null));
        assertEquals(new Attribution("Shop", Attribution.Method.MESSAGE),
                a.attribute("Minecraft", "Could not pass event PlayerJoinEvent to Shop v1.4", null));
        assertEquals(Attribution.NONE, a.attribute("Minecraft", "Shopping is fun v2", null), "whole names only");
        assertEquals(Attribution.NONE, a.attribute("Minecraft", "Something about MyShop v2", null), "not inside other words");
    }

    // ---- collector ----

    private static ErrorCollector collector(AtomicLong clock, int max) {
        return new ErrorCollector(attributor(), max, clock::get);
    }

    @Test
    void sameProblemWithDifferentNumbersIsOneGroup() {
        AtomicLong clock = new AtomicLong(1000);
        ErrorCollector c = collector(clock, 100);
        c.record("ERROR", "Shop", "Failed to load order 17 for 4f2d8a3e-1111-2222-3333-444455556666", null);
        clock.set(2000);
        c.record("ERROR", "Shop", "Failed to load order 98 for 0a0a0a0a-1111-2222-3333-444455556666", null);
        List<ErrorGroup> groups = c.groups();
        assertEquals(1, groups.size());
        ErrorGroup g = groups.get(0);
        assertEquals(2, g.count());
        assertEquals(1000, g.firstSeen());
        assertEquals(2000, g.lastSeen());
        assertEquals("Shop", g.plugin());
        assertTrue(g.message().contains("order 17"), "the first message is the sample: " + g.message());
        assertEquals(8, g.id().length());
        assertEquals(2, c.totalOccurrences());
    }

    @Test
    void differentExceptionsLevelsAndPluginsAreSeparateGroups() {
        ErrorCollector c = collector(new AtomicLong(1), 100);
        c.record("ERROR", "Shop", "boom", new IllegalStateException("a"));
        c.record("ERROR", "Shop", "boom", new IllegalArgumentException("a"));
        c.record("WARN", "Shop", "boom", new IllegalStateException("a"));
        c.record("ERROR", "LuckPerms", "boom", new IllegalStateException("a"));
        assertEquals(4, c.groups().size());
    }

    @Test
    void groupsAreBoundedAndTheOldestSeenIsDroppedFirst() {
        AtomicLong clock = new AtomicLong(0);
        ErrorCollector c = collector(clock, 10);
        for (int i = 0; i < 15; i++) {
            clock.set(i + 1);
            c.record("ERROR", "Shop", "unique " + "x".repeat(i) + " message", null);
        }
        assertEquals(10, c.groups().size());
        assertEquals(15, c.totalOccurrences());
        assertTrue(c.groups().stream().noneMatch(g -> g.firstSeen() == 1), "the oldest was dropped");
        assertEquals(15, c.groups().get(0).lastSeen(), "newest first");
    }

    @Test
    void longMessagesAndStacksAreShortened() {
        ErrorCollector c = collector(new AtomicLong(1), 100);
        Throwable t = thrownIn("com.example.shop.Task");
        c.record("ERROR", "Shop", "m".repeat(2000), t);
        ErrorGroup g = c.groups().get(0);
        assertTrue(g.message().length() <= 303, "" + g.message().length());
        assertTrue(g.stack().startsWith("java.lang.IllegalStateException: bad"), g.stack());
        assertTrue(g.stack().contains("at com.example.shop.Task.run(X.java:10)"), g.stack());
        assertTrue(g.stack().lines().count() <= 9);
    }

    @Test
    void dirtyTrackingRestoreAndClear() {
        ErrorCollector c = collector(new AtomicLong(5), 100);
        c.record("ERROR", "Shop", "one", null);
        assertEquals(1, c.takeDirty().size());
        assertTrue(c.takeDirty().isEmpty(), "nothing changed since");
        c.record("ERROR", "Shop", "one", null);
        List<ErrorGroup> dirty = c.takeDirty();
        assertEquals(1, dirty.size());
        assertEquals(2, dirty.get(0).count());

        ErrorCollector fresh = collector(new AtomicLong(9), 100);
        fresh.restore(dirty.get(0));
        assertTrue(fresh.takeDirty().isEmpty(), "restored data is not written back");
        fresh.record("ERROR", "Shop", "one", null);
        assertEquals(3, fresh.groups().get(0).count(), "counts continue from the stored value");

        fresh.record("ERROR", "LuckPerms", "other", null);
        assertEquals(1, fresh.clear("shop").size());
        assertEquals(1, fresh.groups().size());
        assertEquals(1, fresh.clear(null).size());
        assertTrue(fresh.groups().isEmpty());
    }

    // ---- log capture ----

    @Test
    void log4jCaptureReceivesWarningsAndErrorsButNotInfoOrItsOwnLogger() {
        Configurator.setRootLevel(Level.INFO);
        ErrorCollector c = collector(new AtomicLong(1), 100);
        try (Log4jCapture capture = new Log4jCapture(c, "PmSelf")) {
            capture.install();
            assertTrue(capture.installed());
            LogManager.getLogger("Shop").info("just info");
            LogManager.getLogger("Shop").warn("a warning about 3 things");
            LogManager.getLogger("Shop").error("an error", new IllegalStateException("x"));
            LogManager.getLogger("PmSelf").error("must be ignored");
            List<ErrorGroup> groups = c.groups();
            assertEquals(2, groups.size(), groups.toString());
            assertTrue(groups.stream().anyMatch(g -> g.level().equals("WARN") && g.plugin().equals("Shop")));
            assertTrue(groups.stream().anyMatch(g -> g.level().equals("ERROR") && g.exception().equals("java.lang.IllegalStateException")));
        }
        LogManager.getLogger("Shop").error("after close");
        assertEquals(2, c.groups().size(), "nothing is captured after close()");
    }

    @Test
    void installingTwiceAddsOneAppender() {
        Configurator.setRootLevel(Level.INFO);
        ErrorCollector c = collector(new AtomicLong(1), 100);
        try (Log4jCapture capture = new Log4jCapture(c, "PmSelf")) {
            capture.install();
            capture.install();
            LogManager.getLogger("Shop").error("once");
            assertEquals(1, c.groups().get(0).count());
        }
    }

    // ---- storage ----

    @Test
    void groupsSurviveARoundTripThroughTheDatabase() throws Exception {
        ErrorRepository repo = new ErrorRepository(core.database(), "25565");
        ErrorRepository other = new ErrorRepository(core.database(), "25566");
        ErrorGroup g = new ErrorGroup("abcdef12", "abcdef1234567890", "Shop", Attribution.Method.STACK_TRACE, "ERROR",
                "java.lang.IllegalStateException", "bad thing", "java.lang.IllegalStateException: bad\n    at x.Y.z(Y.java:1)",
                7, 1000, 2000);
        repo.save(List.of(g)).get();
        repo.save(List.of(new ErrorGroup("abcdef12", "abcdef1234567890", "Shop", Attribution.Method.STACK_TRACE, "ERROR",
                "java.lang.IllegalStateException", "bad thing", g.stack(), 9, 1000, 3000))).get();
        List<ErrorGroup> loaded = repo.load().get();
        assertEquals(1, loaded.size());
        assertEquals(9, loaded.get(0).count(), "saving again updates the row");
        assertEquals(g.stack(), loaded.get(0).stack());
        assertEquals("abcdef12", loaded.get(0).id());
        assertEquals(Attribution.Method.STACK_TRACE, loaded.get(0).method());
        assertTrue(other.load().get().isEmpty(), "another server's rows are separate");

        assertEquals(0, repo.deleteOlderThan(2500).get());
        assertEquals(1, repo.deleteOlderThan(3500).get());
        repo.save(List.of(g)).get();
        assertEquals(1, repo.delete("Shop").get());
        assertTrue(repo.load().get().isEmpty());
    }

    // ---- the plugin and /pm errors ----

    private static String drain(ConsoleCommandSenderMock console) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = console.nextComponentMessage()) != null) {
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
    void pluginRunsTheMonitorAndPersistsOnFlush() throws Exception {
        assertNotNull(plugin.errors());
        assertTrue(plugin.errors().running());
        plugin.errors().collector().record("ERROR", "Shop", "persist me", null);
        plugin.errors().flush();
        assertTrue(core.database().awaitQueued(5000));
        ErrorRepository repo = new ErrorRepository(core.database(), String.valueOf(server.getPort()));
        assertEquals(1, repo.load().get().size());
    }

    @Test
    void errorsCommandListsShowsAndClears() throws Exception {
        assertTrue(run("pm errors").contains("No warnings or errors recorded"));
        ErrorCollector c = plugin.errors().collector();
        MockBukkit.createMockPlugin("Shop");
        Throwable t = new IllegalStateException("boom");
        t.setStackTrace(new StackTraceElement[]{new StackTraceElement("dev.nexus.core.Thing", "go", "Thing.java", 3)});
        c.record("ERROR", "Minecraft", "Exception while ticking", t);
        c.record("ERROR", "Minecraft", "Exception while ticking", t);
        c.record("WARN", "Other", "Something odd", null);

        String list = run("pm errors");
        assertTrue(list.contains("2 kind(s)") && list.contains("3 counted this run"), list);
        assertTrue(list.contains("x2 NexusCore") && list.contains("stack trace, best guess"), list);
        assertTrue(list.contains("IllegalStateException: Exception while ticking"), list);
        assertTrue(list.contains("plugin unknown") && list.contains("[WARN]"), list);

        String filtered = run("pm errors nexuscore");
        assertTrue(filtered.contains("x2 NexusCore") && !filtered.contains("Something odd"), filtered);
        assertTrue(run("pm errors Nonexistent").contains("No warnings or errors recorded for Nonexistent"));

        String id = c.groups().stream().filter(g -> g.plugin().equals("NexusCore")).findFirst().orElseThrow().id();
        String detail = run("pm errors show " + id);
        assertTrue(detail.contains("Error " + id) && detail.contains("Plugin: NexusCore"), detail);
        assertTrue(detail.contains("at dev.nexus.core.Thing.go(Thing.java:3)"), detail);
        assertTrue(run("pm errors show nope").contains("No recorded error with id nope"));

        String ask = run("pm errors clear nexuscore");
        assertTrue(ask.contains("Run /pm errors clear nexuscore confirm"), ask);
        assertEquals(2, c.groups().size(), "nothing is removed without confirm");
        assertTrue(run("pm errors clear NexusCore confirm").contains("Removed 1 recorded kind(s) of NexusCore"));
        assertEquals(1, c.groups().size());
        assertTrue(core.database().awaitQueued(5000));
        assertTrue(run("pm errors clear confirm").contains("Removed 1 recorded kind(s)"));
        assertTrue(core.audit() != null);
    }

    @Test
    void errorsClearNeedsItsOwnPermission() throws Exception {
        plugin.errors().collector().record("ERROR", "Shop", "x", null);
        var player = server.addPlayer("Viewer");
        player.addAttachment(plugin, "pluginmanager.use", true);
        player.addAttachment(plugin, "pluginmanager.errors", true);
        player.performCommand("pm errors clear confirm");
        assertEquals(1, plugin.errors().collector().groups().size());
        player.performCommand("pm errors");
        Component c;
        StringBuilder out = new StringBuilder();
        while ((c = player.nextComponentMessage()) != null) {
            out.append(TextFormatter.plain(c)).append('\n');
        }
        assertTrue(out.toString().contains("1 kind(s)"), out.toString());
    }

    @Test
    void timestampsAreRealClockValues() {
        plugin.errors().collector().record("WARN", "X", "t", null);
        long last = plugin.errors().collector().groups().get(0).lastSeen();
        assertTrue(Math.abs(Instant.now().toEpochMilli() - last) < 5000);
        assertFalse(plugin.errors().collector().groups().isEmpty());
    }
}
