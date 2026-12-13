package dev.nexus.scoreboard;

import dev.nexus.core.NexusCore;
import dev.nexus.leaderboards.NexusLeaderboards;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.*;

/** The default layout reads kills and streaks from NexusLeaderboards through its %nexus_stats_...% placeholders. */
@Timeout(120)
class ScoreboardWithLeaderboardsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusLeaderboards leaderboards;
    private NexusScoreboard plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        leaderboards = MockBukkit.load(NexusLeaderboards.class);
        plugin = MockBukkit.load(NexusScoreboard.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(2);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void killsAndStreakAppearOnTheBoard() {
        PlayerMock alice = server.addPlayer("Alice");
        PlayerMock bob = server.addPlayer("Bob");
        assertTrue(core.database().awaitQueued(5000));
        leaderboards.boards().stats().configure(0);
        leaderboards.boards().stats().record(bob, alice);
        leaderboards.boards().stats().record(bob, alice);
        assertTrue(core.database().awaitQueued(5000));
        server.getScheduler().performTicks(3);
        String all = plugin.boards().render(alice).lines().stream()
                .map(c -> PlainTextComponentSerializer.plainText().serialize(c)).reduce("", (a, b) -> a + "|" + b);
        assertTrue(all.contains("Kills 2"), all);
        assertTrue(all.contains("Deaths 0"), all);
        assertTrue(all.contains("Streak 2"), all);
        String bobs = plugin.boards().render(bob).lines().stream()
                .map(c -> PlainTextComponentSerializer.plainText().serialize(c)).reduce("", (a, b) -> a + "|" + b);
        assertTrue(bobs.contains("Deaths 2"), bobs);
    }

    @Test
    void withoutLeaderboardsTheLinesThatNeedThemAreLeftOut() {
        MockBukkit.getMock().getPluginManager().disablePlugin(leaderboards);
        PlayerMock alice = server.addPlayer("Alice");
        String all = plugin.boards().render(alice).lines().stream()
                .map(c -> PlainTextComponentSerializer.plainText().serialize(c)).reduce("", (a, b) -> a + "|" + b);
        assertFalse(all.contains("%nexus_"), all);
        assertFalse(all.contains("Kills"), all);
        assertTrue(all.contains("Player Alice"), all);
    }
}
