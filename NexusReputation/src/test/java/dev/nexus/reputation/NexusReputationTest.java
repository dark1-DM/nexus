package dev.nexus.reputation;

import dev.nexus.core.NexusCore;
import dev.nexus.core.event.DealCompletedEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusReputationTest {

    private ServerMock server;
    private NexusCore core;
    private NexusReputation plugin;
    private ReputationService rep;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusReputation.class);
        rep = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        // tests do not play for an hour
        plugin.settingsFile().set("min-playtime-minutes", 0);
        rep.update(ReputationSettings.from(plugin.settingsFile()));
        server.getScheduler().performTicks(1);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(3);
    }

    private <T> T result(CompletableFuture<T> f) {
        for (int i = 0; i < 400 && !f.isDone(); i++) {
            settle();
            try {
                Thread.sleep(5);
            } catch (InterruptedException ignored) {
            }
        }
        assertTrue(f.isDone(), "future did not finish");
        T v = f.join();
        settle();
        return v;
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        settle();
        return p;
    }

    @Test
    void likesAndDislikesChangeTheScoreAndOneRatingPerPairStands() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        assertEquals(ReputationService.Result.OK, result(rep.rate(a, b.getUniqueId(), 1, "great trader")).result());
        assertEquals(ReputationService.Result.OK, result(rep.rate(c, b.getUniqueId(), 1, "")).result());
        assertEquals(2, result(rep.score(b.getUniqueId())));
        assertEquals(ReputationService.Result.COOLDOWN, result(rep.rate(a, b.getUniqueId(), -1, "changed my mind")).result(), "cooldown guards flip-flopping");
        assertEquals(2, result(rep.score(b.getUniqueId())));
        assertEquals(0, result(rep.score(a.getUniqueId())));
    }

    @Test
    void changingARatingAfterTheCooldownReplacesIt() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        plugin.settingsFile().set("pair-cooldown-hours", 0);
        rep.update(ReputationSettings.from(plugin.settingsFile()));
        result(rep.rate(a, b.getUniqueId(), 1, ""));
        assertEquals(1, result(rep.score(b.getUniqueId())));
        result(rep.rate(a, b.getUniqueId(), -1, "scammer"));
        assertEquals(-1, result(rep.score(b.getUniqueId())), "replaced, not added");
        var received = result(rep.store().received(b.getUniqueId(), 10));
        assertEquals(1, received.size());
        assertEquals("scammer", received.get(0).comment());
    }

    @Test
    void selfRatingNewPlayersAndMissingDealsAreRefused() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        assertEquals(ReputationService.Result.SELF, result(rep.rate(a, a.getUniqueId(), 1, "")).result());
        plugin.settingsFile().set("min-playtime-minutes", 60);
        rep.update(ReputationSettings.from(plugin.settingsFile()));
        assertEquals(ReputationService.Result.TOO_NEW, result(rep.rate(a, b.getUniqueId(), 1, "")).result());
        plugin.settingsFile().set("min-playtime-minutes", 0);
        plugin.settingsFile().set("require-deal", true);
        rep.update(ReputationSettings.from(plugin.settingsFile()));
        assertEquals(ReputationService.Result.NO_DEAL, result(rep.rate(a, b.getUniqueId(), 1, "")).result());
        rep.onDeal(new DealCompletedEvent(a.getUniqueId(), b.getUniqueId(), "test", 5000));
        assertEquals(ReputationService.Result.OK, result(rep.rate(a, b.getUniqueId(), 1, "")).result());
    }

    @Test
    void dealsEarnPointsForBothSidesWithAntiFarmingCaps() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        assertEquals(0, rep.onDeal(new DealCompletedEvent(a.getUniqueId(), b.getUniqueId(), "test", 500)), "under the minimum amount");
        assertEquals(1, rep.onDeal(new DealCompletedEvent(a.getUniqueId(), b.getUniqueId(), "test", 5000)));
        assertEquals(0, rep.onDeal(new DealCompletedEvent(b.getUniqueId(), a.getUniqueId(), "test", 5000)), "same pair again today");
        assertEquals(1, result(rep.score(a.getUniqueId())));
        assertEquals(1, result(rep.score(b.getUniqueId())));
        assertEquals(0, rep.onDeal(new DealCompletedEvent(a.getUniqueId(), a.getUniqueId(), "test", 5000)), "self deals earn nothing");
        // a player's daily cap
        plugin.settingsFile().set("deal.max-points-per-player-per-day", 2);
        rep.update(ReputationSettings.from(plugin.settingsFile()));
        assertEquals(1, rep.onDeal(new DealCompletedEvent(a.getUniqueId(), c.getUniqueId(), "test", 5000)));
        PlayerMock d = join("Dave");
        assertEquals(0, rep.onDeal(new DealCompletedEvent(a.getUniqueId(), d.getUniqueId(), "test", 5000)), "Alice reached 2 points today");
    }

    @Test
    void theDealEventFeedsReputationThroughTheListener() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        server.getPluginManager().callEvent(new DealCompletedEvent(a.getUniqueId(), b.getUniqueId(), "playershops", 20_000));
        for (int i = 0; i < 50 && result(rep.score(a.getUniqueId())) == 0; i++) {
            server.getScheduler().performTicks(2);
            try {
                Thread.sleep(10);
            } catch (InterruptedException ignored) {
            }
        }
        assertEquals(1, result(rep.score(a.getUniqueId())));
        assertEquals(1, result(rep.score(b.getUniqueId())));
    }

    @Test
    void levelsFollowTheScoreAndTopIsOrdered() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        assertTrue(rep.level(0).contains("Newcomer"));
        assertTrue(rep.level(7).contains("Trusted"));
        assertTrue(rep.level(-2).contains("Doubtful"));
        result(rep.rate(a, b.getUniqueId(), 1, ""));
        result(rep.rate(c, b.getUniqueId(), 1, ""));
        result(rep.rate(b, a.getUniqueId(), 1, ""));
        var top = result(rep.store().top(10));
        assertEquals(b.getUniqueId(), top.get(0).player());
        assertEquals(2, top.get(0).score());
    }

    @Test
    void commentsAreCleaned() {
        assertEquals("redhello/red world", ReputationService.clean("<red>hello</red> world", 80));
        assertEquals("abc", ReputationService.clean("abcdef", 3));
        assertFalse(ReputationService.clean("a<b>c", 80).contains("<"));
    }

    @Test
    void commandsWork() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        server.dispatchCommand(a, "rep like Bob nice");
        settle();
        for (int i = 0; i < 20; i++) {
            server.getScheduler().performTicks(2);
            try {
                Thread.sleep(10);
            } catch (InterruptedException ignored) {
            }
        }
        assertEquals(1, result(rep.score(b.getUniqueId())));
        server.dispatchCommand(a, "rep Bob");
        server.dispatchCommand(a, "rep top");
        settle();
    }
}
