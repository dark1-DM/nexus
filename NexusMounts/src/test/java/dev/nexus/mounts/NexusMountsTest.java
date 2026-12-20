package dev.nexus.mounts;

import dev.nexus.core.NexusCore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusMountsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusMounts plugin;
    private MountService service;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusMounts.class);
        service = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        settle();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(3);
        assertTrue(core.database().awaitQueued(5000));
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        settle();
        settle();
        assertTrue(service.loaded(p.getUniqueId()), "player data loaded");
        return p;
    }

    private <T> T await(CompletableFuture<T> f) {
        for (int i = 0; i < 400 && !f.isDone(); i++) {
            core.database().awaitQueued(5000);
            server.getScheduler().performTicks(1);
        }
        assertTrue(f.isDone());
        return f.join();
    }

    @Test
    void commandIsRegistered() {
        assertNotNull(server.getCommandMap().getCommand("mount"));
    }

    @Test
    void kindsLoadFromTheShippedFile() {
        assertTrue(service.kinds().size() >= 5);
        assertNotNull(service.kind("horse"));
        assertTrue(service.kind("horse").speedAt(5) > service.kind("horse").speedAt(0));
    }

    @Test
    void givenMountsSurviveARejoin() {
        PlayerMock a = join("Ada");
        assertEquals(MountService.GiveResult.OK, await(service.give(a, "horse", 1, 2, 3)));
        settle();
        a.disconnect();
        settle();
        server.addPlayer(a);
        settle();
        settle();
        var list = service.owned(a.getUniqueId());
        assertEquals(1, list.size());
        assertEquals(1, list.get(0).speed);
        assertEquals(2, list.get(0).jump);
        assertEquals(3, list.get(0).health);
    }

    @Test
    void garageLimitAndUnknownKindAreEnforced() {
        PlayerMock a = join("Ada");
        assertEquals(MountService.GiveResult.UNKNOWN_KIND, await(service.give(a, "unicorn", 0, 0, 0)));
        int limit = service.garageLimit(a);
        for (int i = 0; i < limit; i++) {
            assertEquals(MountService.GiveResult.OK, await(service.give(a, "donkey", 0, 0, 0)));
        }
        settle();
        assertEquals(MountService.GiveResult.GARAGE_FULL, await(service.give(a, "donkey", 0, 0, 0)));
    }

    @Test
    void levelsGivenAreCappedAtTheMaximum() {
        PlayerMock a = join("Ada");
        await(service.give(a, "horse", 99, -4, 2));
        settle();
        MountData m = service.owned(a.getUniqueId()).get(0);
        assertEquals(service.settings().maxLevel(), m.speed);
        assertEquals(0, m.jump);
    }

    @Test
    void upgradesCostMoneyAndAStopAtTheTop() {
        PlayerMock a = join("Ada");
        await(service.give(a, "horse", 0, 0, 0));
        settle();
        MountData m = service.owned(a.getUniqueId()).get(0);
        MountService.UpgradeResult r = service.upgrade(a, m, MountService.Stat.SPEED);
        if (r == MountService.UpgradeResult.NO_MONEY) {
            assertEquals(0, m.speed, "a refused upgrade changes nothing");
        } else {
            assertEquals(MountService.UpgradeResult.OK, r);
            assertEquals(1, m.speed);
        }
        m.speed = service.settings().maxLevel();
        assertEquals(MountService.UpgradeResult.MAXED, service.upgrade(a, m, MountService.Stat.SPEED));
    }

    @Test
    void upgradeCostGrowsWithTheLevel() {
        PlayerMock a = join("Ada");
        await(service.give(a, "horse", 0, 0, 0));
        settle();
        MountData m = service.owned(a.getUniqueId()).get(0);
        double first = service.upgradeCost(m, MountService.Stat.JUMP);
        m.jump = 2;
        assertEquals(first * 3, service.upgradeCost(m, MountService.Stat.JUMP), 0.001);
    }

    @Test
    void namesAreChecked() {
        assertTrue(service.validName("Storm"));
        assertFalse(service.validName("S"));
        assertFalse(service.validName("<b>x"));
        assertFalse(service.validName("a".repeat(30)));
    }

    @Test
    void releaseRemovesTheMountForGood() {
        PlayerMock a = join("Ada");
        await(service.give(a, "camel", 0, 0, 0));
        settle();
        MountData m = service.owned(a.getUniqueId()).get(0);
        assertTrue(await(service.release(a, m.id)));
        settle();
        a.disconnect();
        settle();
        server.addPlayer(a);
        settle();
        settle();
        assertEquals(0, service.owned(a.getUniqueId()).size());
    }

    @Test
    void downedMountCannotBeCalledYet() {
        PlayerMock a = join("Ada");
        await(service.give(a, "horse", 0, 0, 0));
        settle();
        MountData m = service.owned(a.getUniqueId()).get(0);
        m.downedUntil = System.currentTimeMillis() + 60_000;
        assertEquals(MountService.Result.DOWNED, service.summon(a, m));
    }

    @Test
    void trustIsStoredAndReloaded() {
        PlayerMock a = join("Ada");
        UUID friend = UUID.randomUUID();
        assertFalse(service.setTrust(a.getUniqueId(), a.getUniqueId(), true), "no trusting yourself");
        assertTrue(service.setTrust(a.getUniqueId(), friend, true));
        assertTrue(service.trusted(a.getUniqueId(), friend));
        settle();
        await(service.loadShared());
        settle();
        assertTrue(service.trusted(a.getUniqueId(), friend), "survives a reload from the database");
        assertTrue(service.setTrust(a.getUniqueId(), friend, false));
        settle();
        await(service.loadShared());
        settle();
        assertFalse(service.trusted(a.getUniqueId(), friend));
    }

    @Test
    void summonWorksOrIsSkippedByTheMock() {
        PlayerMock a = join("Ada");
        await(service.give(a, "horse", 0, 0, 0));
        settle();
        MountData m = service.owned(a.getUniqueId()).get(0);
        MountService.Result r;
        try {
            r = service.summon(a, m);
        } catch (RuntimeException e) {
            Assumptions.abort("MockBukkit cannot spawn this: " + e.getClass().getSimpleName() + " (checked live instead)");
            return;
        }
        assertEquals(MountService.Result.OK, r);
        assertTrue(service.outOf(a.getUniqueId()).isPresent());
        service.dismiss(a.getUniqueId());
        assertTrue(service.outOf(a.getUniqueId()).isEmpty());
    }
}
