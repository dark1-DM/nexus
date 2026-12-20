package dev.nexus.warps;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.world.WorldMock;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Player-warp slots bought with money, the default creation price and the default teleport price. */
class WarpSlotsAndDefaultCostTest {

    private ServerMock server;
    private NexusCore core;
    private NexusWarps plugin;
    private WorldMock world;
    private TestEconomy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        core.teleports().setExecutor((player, location) -> CompletableFuture.completedFuture(player.teleport(location)));
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusWarps.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        for (int i = 0; i < 100 && !plugin.warps().slots().loaded(p.getUniqueId()); i++) {
            Thread.sleep(20);
            settle();
        }
        drain(p);
        return p;
    }

    private static String drain(PlayerMock p) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = p.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private String waitFor(PlayerMock p, String expected) throws Exception {
        StringBuilder seen = new StringBuilder();
        for (int i = 0; i < 150 && !seen.toString().contains(expected); i++) {
            Thread.sleep(20);
            settle();
            seen.append(drain(p));
        }
        return seen.toString();
    }

    private Location ground(double x, double z) {
        world.getBlockAt((int) Math.floor(x), 63, (int) Math.floor(z)).setType(Material.STONE);
        return new Location(world, x, 64, z);
    }

    @Test
    void creatingAWarpCostsTheConfiguredPrice() throws Exception {
        PlayerMock p = join("Alex");
        economy.balances.put(p.getUniqueId(), 1100.0);
        p.setLocation(ground(5.5, 5.5));
        p.performCommand("setwarp first");
        assertTrue(drain(p).contains("created"));
        assertEquals(100.0, economy.balances.get(p.getUniqueId()), 0.001);
    }

    @Test
    void boughtSlotAllowsASecondWarp() throws Exception {
        PlayerMock p = join("Alex");
        economy.balances.put(p.getUniqueId(), 100_000.0);
        p.setLocation(ground(5.5, 5.5));
        p.performCommand("setwarp first");
        p.performCommand("setwarp second");
        assertTrue(drain(p).contains("limit"));
        assertTrue(plugin.warps().get("second").isEmpty());

        double before = economy.balances.get(p.getUniqueId());
        p.performCommand("warps buy");
        assertTrue(waitFor(p, "Warp slot bought").contains("Warp slot bought"));
        assertEquals(before - 5000.0, economy.balances.get(p.getUniqueId()), 0.001);
        p.performCommand("setwarp second");
        assertTrue(plugin.warps().get("second").isPresent());
    }

    @Test
    void notEnoughMoneyBuysNothing() throws Exception {
        PlayerMock p = join("Alex");
        economy.balances.put(p.getUniqueId(), 4999.0);
        int before = plugin.warps().limit(p);
        p.performCommand("warps buy");
        assertTrue(waitFor(p, "costs").contains("costs"));
        assertEquals(4999.0, economy.balances.get(p.getUniqueId()), 0.001);
        assertEquals(before, plugin.warps().limit(p));
    }

    @Test
    void visitorsPayTheDefaultTeleportPriceOnServerWarps() throws Exception {
        PlayerMock op = join("Op");
        op.setOp(true);
        op.setLocation(ground(40.5, 40.5));
        op.performCommand("warps server hub");
        PlayerMock p = join("Alex");
        p.setLocation(ground(0.5, 0.5));
        economy.balances.put(p.getUniqueId(), 100.0);
        p.performCommand("warp hub");
        server.getScheduler().performTicks(200);
        assertEquals(40, p.getLocation().getBlockX());
        assertEquals(85.0, economy.balances.get(p.getUniqueId()), 0.001);
    }
}
