package dev.nexus.claims;

import dev.nexus.core.NexusCore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Daily land upkeep: who pays, what happens when they cannot, and that towns are left alone. */
class ClaimUpkeepTest {

    private static final long DAY = 86_400_000L;

    private ServerMock server;
    private NexusCore core;
    private NexusClaims plugin;
    private TestEconomy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusClaims.class);
        plugin.settingsFile().set("claims.cost-per-chunk", 0);
        plugin.settingsFile().set("upkeep.enabled", true);
        plugin.settingsFile().set("upkeep.cost-per-chunk-per-day", 2.0);
        plugin.settingsFile().set("upkeep.free-chunks", 4);
        plugin.settingsFile().set("upkeep.grace-days", 3);
        plugin.settingsFile().save();
        plugin.reload();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void claim(PlayerMock p, int chunks) {
        for (int i = 0; i < chunks; i++) {
            plugin.claims().claimFor(p.getUniqueId(), p.getName(), new ChunkPos("world", i, 0));
        }
    }

    @Test
    void ownersPayOnlyForChunksBeyondTheFreeOnesOncePerDay() {
        PlayerMock p = server.addPlayer("Alex");
        claim(p, 10);
        economy.balances.put(p.getUniqueId(), 100.0);
        ClaimUpkeep up = plugin.upkeep();
        assertEquals(12.0, up.dailyCost(p.getUniqueId()), 0.001);

        long t0 = 1_000_000_000L;
        up.run(t0); // first sight: nothing is charged, the first charge is a day away
        assertEquals(100.0, economy.balances.get(p.getUniqueId()), 0.001);
        up.run(t0 + DAY - 1000);
        assertEquals(100.0, economy.balances.get(p.getUniqueId()), 0.001);
        up.run(t0 + DAY + 1000);
        assertEquals(88.0, economy.balances.get(p.getUniqueId()), 0.001);
        up.run(t0 + DAY + 2000); // same day again
        assertEquals(88.0, economy.balances.get(p.getUniqueId()), 0.001);
        up.run(t0 + 2 * DAY + 5000);
        assertEquals(76.0, economy.balances.get(p.getUniqueId()), 0.001);
    }

    @Test
    void landWithinTheFreeChunksCostsNothing() {
        PlayerMock p = server.addPlayer("Alex");
        claim(p, 4);
        economy.balances.put(p.getUniqueId(), 50.0);
        long t0 = 1_000_000_000L;
        plugin.upkeep().run(t0);
        plugin.upkeep().run(t0 + 3 * DAY);
        assertEquals(50.0, economy.balances.get(p.getUniqueId()), 0.001);
        assertEquals(-1, plugin.upkeep().untilDue(p.getUniqueId(), t0));
    }

    @Test
    void unpaidDaysAreAddedUpAndPaidTogetherWhenTheMoneyComes() {
        PlayerMock p = server.addPlayer("Alex");
        claim(p, 10);
        ClaimUpkeep up = plugin.upkeep();
        long t0 = 1_000_000_000L;
        up.run(t0);
        up.run(t0 + DAY + 1);
        up.run(t0 + 2 * DAY + 2);
        assertEquals(2, up.overdueDays(p.getUniqueId()));
        assertEquals(1, plugin.claims().claimsOf(p.getUniqueId()).size(), "still within the grace days");

        economy.balances.put(p.getUniqueId(), 100.0);
        up.run(t0 + 3 * DAY + 3);
        assertEquals(0, up.overdueDays(p.getUniqueId()));
        assertEquals(100.0 - 3 * 12.0, economy.balances.get(p.getUniqueId()), 0.001, "three unpaid days at once");
    }

    @Test
    void claimsAreReleasedWhenTheGraceDaysRunOut() {
        PlayerMock p = server.addPlayer("Alex");
        claim(p, 10);
        ClaimUpkeep up = plugin.upkeep();
        long t = 1_000_000_000L;
        up.run(t);
        for (int day = 1; day <= 3; day++) {
            up.run(t + day * DAY + day);
            assertEquals(1, plugin.claims().claimsOf(p.getUniqueId()).size(), "day " + day);
        }
        up.run(t + 4 * DAY + 4);
        assertTrue(plugin.claims().claimsOf(p.getUniqueId()).isEmpty());
    }

    @Test
    void townsAndServerClaimsAreNotCharged() {
        UUID town = UUID.randomUUID();
        for (int i = 0; i < 10; i++) {
            plugin.claims().claimFor(town, "Springfield", new ChunkPos("world", i, 5));
        }
        long t = 1_000_000_000L;
        for (int day = 0; day <= 10; day++) {
            plugin.upkeep().run(t + day * DAY + day);
        }
        assertEquals(10, plugin.claims().chunkCount(town));
    }

    @Test
    void nothingIsChargedWhenUpkeepIsOffOrThereIsNoEconomy() {
        PlayerMock p = server.addPlayer("Alex");
        claim(p, 10);
        economy.balances.put(p.getUniqueId(), 100.0);
        plugin.settingsFile().set("upkeep.enabled", false);
        plugin.upkeep().configure(plugin.settingsFile());
        long t = 1_000_000_000L;
        plugin.upkeep().run(t);
        plugin.upkeep().run(t + 5 * DAY);
        assertEquals(100.0, economy.balances.get(p.getUniqueId()), 0.001);

        plugin.settingsFile().set("upkeep.enabled", true);
        plugin.upkeep().configure(plugin.settingsFile());
        core.economy().setProvider(null);
        for (int day = 6; day < 30; day++) {
            plugin.upkeep().run(t + day * DAY);
        }
        assertEquals(1, plugin.claims().claimsOf(p.getUniqueId()).size(), "no economy: nobody falls behind");
        assertEquals(0, plugin.upkeep().overdueDays(p.getUniqueId()));
    }
}
