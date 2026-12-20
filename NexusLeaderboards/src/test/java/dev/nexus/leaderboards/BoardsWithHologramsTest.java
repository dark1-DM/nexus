package dev.nexus.leaderboards;

import dev.nexus.core.NexusCore;
import dev.nexus.core.placeholder.TextPlaceholders;
import dev.nexus.holograms.Hologram;
import dev.nexus.holograms.HologramService;
import dev.nexus.holograms.NexusHolograms;
import org.bukkit.Location;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.*;

/** Ranking holograms with the real NexusHolograms plugin loaded. */
@Timeout(120)
class BoardsWithHologramsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusLeaderboards plugin;
    private org.bukkit.World world;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        world.loadChunk(0, 0);
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        MockBukkit.load(NexusHolograms.class);
        plugin = MockBukkit.load(NexusLeaderboards.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(2);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(3);
    }

    @Test
    void aRankingHologramShowsTheCurrentLeader() throws Exception {
        PlayerMock a = server.addPlayer("Alice");
        PlayerMock b = server.addPlayer("Bob");
        settle();
        plugin.boards().stats().configure(0);
        plugin.boards().stats().record(b, a);
        settle();
        plugin.boards().refresh(plugin.boards().registry().get("kills")).get();
        settle();

        Metric kills = plugin.boards().registry().get("kills");
        assertTrue(HologramBoards.create(plugin, kills, "topkills", new Location(world, 8, 70, 8)));
        HologramService holograms = server.getServicesManager().load(HologramService.class);
        Hologram h = holograms.get("topkills");
        assertNotNull(h);
        assertTrue(h.lines().size() >= 2, "a title and at least one ranking line");
        // The second line is "#1 <name> - <value>" once its placeholders are filled in.
        String first = TextPlaceholders.apply(core, null, h.lines().get(1).content());
        assertTrue(first.contains("Alice"), first);
        assertFalse(HologramBoards.create(plugin, kills, "topkills", new Location(world, 8, 70, 8)), "the name is taken");
    }

    @Test
    void theHologramCommandReportsAMissingHologramsPlugin() {
        server.getPluginManager().disablePlugin(server.getPluginManager().getPlugin("NexusHolograms"));
        Metric kills = plugin.boards().registry().get("kills");
        assertFalse(HologramBoards.create(plugin, kills, "x", new Location(world, 0, 70, 0)));
    }
}
