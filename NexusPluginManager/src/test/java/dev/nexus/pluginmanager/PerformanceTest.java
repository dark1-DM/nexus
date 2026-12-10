package dev.nexus.pluginmanager;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.pluginmanager.perf.ServerMetrics;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PerformanceTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        MockBukkit.load(NexusPluginManager.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private String run(String command) {
        ConsoleCommandSenderMock console = server.getConsoleSender();
        while (console.nextComponentMessage() != null) {
            // clear earlier output
        }
        server.dispatchCommand(console, command);
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = console.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    @Test
    void metricsReadWithoutFailingAndNeverInventValues() {
        ServerMetrics m = ServerMetrics.read(server);
        assertTrue(m.usedMemoryMb() > 0 && m.maxMemoryMb() >= m.usedMemoryMb());
        assertTrue(m.uptimeSeconds() >= 0);
        assertEquals(0, m.onlinePlayers());
        assertTrue(m.worlds().stream().anyMatch(w -> w.name().equals("world")));
        m.worlds().forEach(w -> assertTrue(w.chunks() >= -1 && w.entities() >= -1));
    }

    @Test
    void performanceCommandPrintsWhatTheServerProvides() {
        String out = run("pm performance");
        assertTrue(out.contains("Performance - this moment"), out);
        assertTrue(out.contains("TPS (1m / 5m / 15m):") && out.contains("Average tick time:"), out);
        assertTrue(out.contains("Memory:") && out.contains("MB used of"), out);
        assertTrue(out.contains("JVM uptime:") && out.contains("Players online: 0"), out);
        assertTrue(out.contains("- world chunks"), out);
        assertTrue(out.contains("Nexus database: SQLITE") || out.contains("Nexus database:"), out);
        assertTrue(out.contains("spark is not installed, so it is not available here"), out);
        MockBukkit.createMockPlugin("spark");
        assertTrue(run("pm perf").contains("spark is installed"));
    }
}
