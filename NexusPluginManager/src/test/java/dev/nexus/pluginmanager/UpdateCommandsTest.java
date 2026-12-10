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

class UpdateCommandsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusPluginManager plugin;
    private Plugin shop;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusPluginManager.class);
        shop = MockBukkit.createMockPlugin("Shop");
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

    @Test
    void offByDefaultAndSaysSo() throws Exception {
        assertFalse(plugin.updates().enabled());
        String out = run("pm updates");
        assertTrue(out.contains("Update checks are off"), out);
        assertTrue(run("pm updates check").contains("Update checks are off"));
    }

    @Test
    void enabledWithoutSourcesExplains() throws Exception {
        plugin.settings().raw().set("updates.enabled", true);
        assertTrue(run("pm updates").contains("No update check has run"));
        assertTrue(run("pm updates check").contains("No update sources are configured"));
        assertTrue(run("pm updates check Nope").contains("No plugin named Nope"));
    }

    @Test
    void badSourceIsReported() throws Exception {
        plugin.settings().raw().set("updates.enabled", true);
        plugin.settings().raw().set("updates.sources.Shop", "ftp:whatever");
        assertTrue(run("pm updates check").contains("Source of Shop is not understood"));
    }
}
