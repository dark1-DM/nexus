package dev.nexus.homes;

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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Home slots bought with money, and the cost of teleporting home. */
class HomeSlotsAndCostTest {

    private ServerMock server;
    private NexusCore core;
    private NexusHomes plugin;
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
        plugin = MockBukkit.load(NexusHomes.class);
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
        settle();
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
    void boughtSlotRaisesTheLimitAndTakesTheListedPrice() throws Exception {
        PlayerMock p = join("Alex");
        economy.balances.put(p.getUniqueId(), 10000.0);
        int before = plugin.homes().limit(p);
        p.performCommand("homes buy");
        assertTrue(waitFor(p, "Home slot bought").contains("Home slot bought"));
        assertEquals(before + 1, plugin.homes().limit(p));
        assertEquals(8000.0, economy.balances.get(p.getUniqueId()), 0.001, "first slot costs 2000");

        p.performCommand("homes buy");
        waitFor(p, "Home slot bought");
        assertEquals(3000.0, economy.balances.get(p.getUniqueId()), 0.001, "second slot costs 5000");
        assertEquals(before + 2, plugin.homes().limit(p));
    }

    @Test
    void slotsSurviveRejoinAndArePerPlayer() throws Exception {
        PlayerMock p = join("Alex");
        economy.balances.put(p.getUniqueId(), 2000.0);
        p.performCommand("homes buy");
        waitFor(p, "Home slot bought");
        int limit = plugin.homes().limit(p);
        java.util.UUID id = p.getUniqueId();
        p.disconnect();
        settle();
        PlayerMock again = new PlayerMock(server, "Alex", id);
        server.addPlayer(again);
        for (int i = 0; i < 100 && !plugin.homes().slots().loaded(again.getUniqueId()); i++) {
            Thread.sleep(20);
            settle();
        }
        assertEquals(limit, plugin.homes().limit(again));
        PlayerMock other = join("Blake");
        assertEquals(limit - 1, plugin.homes().limit(other));
    }

    @Test
    void poorPlayerPaysNothingAndGetsNothing() throws Exception {
        PlayerMock p = join("Alex");
        economy.balances.put(p.getUniqueId(), 1999.0);
        int before = plugin.homes().limit(p);
        p.performCommand("homes buy");
        String text = waitFor(p, "costs");
        assertTrue(text.contains("costs"), text);
        assertEquals(1999.0, economy.balances.get(p.getUniqueId()), 0.001);
        assertEquals(before, plugin.homes().limit(p));
    }

    @Test
    void stopsAtTheLastListedPrice() throws Exception {
        PlayerMock p = join("Alex");
        economy.balances.put(p.getUniqueId(), 100_000_000.0);
        int max = plugin.homes().settings().slotPrices().max();
        for (int i = 0; i < max; i++) {
            p.performCommand("homes buy");
            waitFor(p, "Home slot bought");
        }
        double after = economy.balances.get(p.getUniqueId());
        p.performCommand("homes buy");
        assertTrue(waitFor(p, "every home slot").contains("every home slot"));
        assertEquals(after, economy.balances.get(p.getUniqueId()), 0.001);
    }

    @Test
    void newSlotLetsThePlayerSetAnotherHome() throws Exception {
        PlayerMock p = join("Alex");
        economy.balances.put(p.getUniqueId(), 2000.0);
        p.setLocation(ground(5.5, 5.5));
        for (String n : new String[]{"a", "b", "c"}) {
            p.performCommand("sethome " + n);
        }
        settle();
        drain(p);
        p.performCommand("sethome d");
        assertTrue(drain(p).contains("home limit"));
        p.performCommand("homes buy");
        waitFor(p, "Home slot bought");
        p.performCommand("sethome d");
        assertTrue(drain(p).contains("Home d set"));
    }

    @Test
    void teleportingHomeCostsMoneyAfterArrivingAndNothingWithoutBalance() throws Exception {
        PlayerMock p = join("Alex");
        p.setLocation(ground(10.5, 10.5));
        p.performCommand("sethome base");
        settle();
        drain(p);
        p.setLocation(ground(50.5, 50.5));

        economy.balances.put(p.getUniqueId(), 5.0);
        p.performCommand("home base");
        server.getScheduler().performTicks(200);
        assertTrue(drain(p).contains("costs"), "too poor");
        assertEquals(50, p.getLocation().getBlockX());

        economy.balances.put(p.getUniqueId(), 100.0);
        p.performCommand("home base");
        server.getScheduler().performTicks(200);
        assertEquals(10, p.getLocation().getBlockX());
        assertEquals(90.0, economy.balances.get(p.getUniqueId()), 0.001);
    }

    @Test
    void bypassPermissionAndMissingEconomyKeepTeleportsFree() throws Exception {
        PlayerMock p = join("Alex");
        assertTrue(plugin.homes().teleportPrice(p) > 0);
        p.addAttachment(plugin, "nexushomes.bypass.cost", true);
        assertEquals(0.0, plugin.homes().teleportPrice(p));
        PlayerMock q = join("Blake");
        core.economy().setProvider(null);
        assertFalse(core.economy().isAvailable());
        assertEquals(0.0, plugin.homes().teleportPrice(q));
    }
}
