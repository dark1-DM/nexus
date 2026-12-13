package dev.nexus.scoreboard;

import dev.nexus.core.NexusCore;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.World;
import org.bukkit.scoreboard.DisplaySlot;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusScoreboardTest {

    private ServerMock server;
    private NexusCore core;
    private NexusScoreboard plugin;
    private BoardService boards;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusScoreboard.class);
        boards = plugin.boards();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(2);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static String plain(Component c) {
        return PlainTextComponentSerializer.plainText().serialize(c);
    }

    private void layouts(String yaml) throws IOException {
        Files.writeString(Path.of(plugin.getDataFolder().getPath(), "layouts.yml"), yaml);
        assertTrue(plugin.reload());
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    @Test
    void defaultLayoutsAreRead() {
        assertNotNull(boards.layouts().get("default"));
        assertNotNull(boards.layouts().animation("shine"));
    }

    @Test
    void tokensAreFilledIn() {
        PlayerMock alice = server.addPlayer("Alice");
        server.addPlayer("Bob");
        var r = boards.render(alice);
        assertNotNull(r);
        assertEquals("default", r.layoutId());
        String all = r.lines().stream().map(NexusScoreboardTest::plain).reduce("", (a, b) -> a + "|" + b);
        assertTrue(all.contains("Player Alice"), all);
        assertTrue(all.contains("Online 2/"), all);
        assertTrue(plain(r.footer()).contains("Online 2"));
    }

    @Test
    void sidebarIsCreatedAndReused() {
        PlayerMock alice = server.addPlayer("Alice");
        boards.refresh(alice);
        assertTrue(boards.hasBoard(alice.getUniqueId()));
        var board = boards.boardOf(alice.getUniqueId());
        assertSame(board, alice.getScoreboard());
        assertNotNull(board.getObjective(DisplaySlot.SIDEBAR));
        boards.refresh(alice);
        assertSame(board, boards.boardOf(alice.getUniqueId()), "an unchanged board must not be rebuilt");
    }

    @Test
    void linesFollowTheLayoutAndAreCapped() throws IOException {
        layouts("""
                layouts:
                  default:
                    title: "T"
                    lines: ["one", "two", "three", "four"]
                """);
        var cfg = plugin.settingsFile();
        cfg.set("max-lines", 3);
        cfg.save();
        PlayerMock alice = server.addPlayer("Alice");
        plugin.reload();
        var r = boards.render(alice);
        assertEquals(List.of("one", "two", "three"), r.lines().stream().map(NexusScoreboardTest::plain).toList());
    }

    @Test
    void worldLayoutWinsByPriority() throws IOException {
        server.addSimpleWorld("nether");
        layouts("""
                layouts:
                  default:
                    priority: 0
                    lines: ["base"]
                  hell:
                    priority: 10
                    worlds: [nether]
                    lines: ["fire"]
                """);
        PlayerMock alice = server.addPlayer("Alice");
        assertEquals("default", boards.render(alice).layoutId());
        World nether = server.getWorld("nether");
        alice.teleport(nether.getSpawnLocation());
        assertEquals("hell", boards.render(alice).layoutId());
    }

    @Test
    void permissionLayoutNeedsThePermission() throws IOException {
        layouts("""
                layouts:
                  default:
                    lines: ["base"]
                  staff:
                    priority: 50
                    permission: test.staff
                    lines: ["staff"]
                """);
        PlayerMock alice = server.addPlayer("Alice");
        assertEquals("default", boards.render(alice).layoutId());
        alice.addAttachment(plugin, "test.staff", true);
        assertEquals("staff", boards.render(alice).layoutId());
    }

    @Test
    void animationsAdvanceWithTheClock() throws IOException {
        layouts("""
                animations:
                  blink:
                    interval: 10
                    frames: ["A", "B"]
                layouts:
                  default:
                    lines: ["{anim:blink}"]
                """);
        PlayerMock alice = server.addPlayer("Alice");
        String first = plain(boards.render(alice).lines().get(0));
        boards.tick();
        String second = plain(boards.render(alice).lines().get(0));
        assertEquals("A", first);
        assertEquals("B", second, "one tick of 10 ticks moves the 10-tick animation by a frame");
    }

    @Test
    void nexusPlaceholdersWorkWithoutPlaceholderApi() throws IOException {
        core.placeholders().register("stats", (p, params) -> params.equals("kills") ? "42" : null);
        layouts("""
                layouts:
                  default:
                    lines: ["Kills %nexus_stats_kills%"]
                """);
        PlayerMock alice = server.addPlayer("Alice");
        assertEquals("Kills 42", plain(boards.render(alice).lines().get(0)));
    }

    @Test
    void switchingTheSidebarOffRemovesItAndIsRemembered() {
        PlayerMock alice = server.addPlayer("Alice");
        boards.refresh(alice);
        assertTrue(boards.hasBoard(alice.getUniqueId()));
        assertFalse(dev.nexus.scoreboard.command.ScoreboardCommands.toggle(boards, alice, false));
        boards.refresh(alice);
        assertFalse(boards.hasBoard(alice.getUniqueId()));
        assertSame(server.getScoreboardManager().getMainScoreboard(), alice.getScoreboard());
        settle();
        // A second store reading the same table sees the switch (a restart).
        try {
            var again = new PrefStore(core.database());
            assertFalse(again.sidebarOn(alice.getUniqueId()));
            assertTrue(again.tabOn(alice.getUniqueId()));
        } catch (java.sql.SQLException e) {
            fail(e);
        }
        dev.nexus.scoreboard.command.ScoreboardCommands.toggle(boards, alice, false);
        settle();
        boards.refresh(alice);
        assertTrue(boards.hasBoard(alice.getUniqueId()));
    }

    @Test
    void disabledWorldsGetNothing() {
        plugin.settingsFile().set("disabled-worlds", List.of("world"));
        plugin.settingsFile().save();
        plugin.reload();
        PlayerMock alice = server.addPlayer("Alice");
        boards.refresh(alice);
        assertFalse(boards.hasBoard(alice.getUniqueId()));
    }

    @Test
    void brokenLayoutsKeepTheOldOnes() throws IOException {
        Files.writeString(Path.of(plugin.getDataFolder().getPath(), "layouts.yml"), "layouts: [unclosed\n  - x: : :");
        assertFalse(plugin.reload());
        assertNotNull(boards.layouts().get("default"));
    }

    @Test
    void playerWithoutAnyMatchingLayoutGetsNoBoard() throws IOException {
        layouts("""
                layouts:
                  other:
                    worlds: [elsewhere]
                    lines: ["x"]
                """);
        PlayerMock alice = server.addPlayer("Alice");
        assertNull(boards.render(alice));
        boards.refresh(alice);
        assertFalse(boards.hasBoard(alice.getUniqueId()));
    }

    @Test
    void quittingAndStoppingLeaveNothingBehind() {
        PlayerMock alice = server.addPlayer("Alice");
        boards.refresh(alice);
        assertTrue(boards.hasBoard(alice.getUniqueId()));
        boards.stop();
        assertFalse(boards.hasBoard(alice.getUniqueId()));
        assertSame(server.getScoreboardManager().getMainScoreboard(), alice.getScoreboard());
    }

    @Test
    void reloadDoesNotStackTasksOrListeners() {
        PlayerMock alice = server.addPlayer("Alice");
        for (int i = 0; i < 3; i++) {
            plugin.reload();
        }
        long before = server.getScheduler().getPendingTasks().stream().filter(t -> t.getOwner() == plugin).count();
        plugin.reload();
        long after = server.getScheduler().getPendingTasks().stream().filter(t -> t.getOwner() == plugin).count();
        assertEquals(before, after);
        assertEquals(1, java.util.Arrays.stream(org.bukkit.event.player.PlayerQuitEvent.getHandlerList().getRegisteredListeners())
                .filter(l -> l.getPlugin() == plugin).count());
        server.getScheduler().performTicks(40);
        assertTrue(boards.hasBoard(alice.getUniqueId()));
    }

    @Test
    void toggleCommandAndMenuWork() {
        PlayerMock alice = server.addPlayer("Alice");
        boards.refresh(alice);
        alice.performCommand("sb toggle");
        assertFalse(boards.prefs().sidebarOn(alice.getUniqueId()));
        alice.performCommand("sb toggle tab");
        assertFalse(boards.prefs().tabOn(alice.getUniqueId()));
        alice.performCommand("sb");
        server.getScheduler().performTicks(2);
        assertEquals(36, alice.getOpenInventory().getTopInventory().getSize());
    }

    @Test
    void anOrdinaryPlayerCannotReloadOrToggleOthers() {
        PlayerMock alice = server.addPlayer("Alice");
        PlayerMock bob = server.addPlayer("Bob");
        alice.performCommand("sb toggle sidebar Bob");
        assertTrue(boards.prefs().sidebarOn(bob.getUniqueId()));
        alice.performCommand("sb reload");
        assertTrue(boards.prefs().sidebarOn(alice.getUniqueId()));
    }
}
