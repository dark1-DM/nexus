package dev.nexus.duels;

import dev.nexus.core.NexusCore;
import dev.nexus.core.util.StoredLocation;
import dev.nexus.duels.menu.DuelsMenu;
import dev.nexus.duels.menu.LadderMenu;
import dev.nexus.economy.NexusEconomy;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.event.entity.EntityDamageEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.net.InetSocketAddress;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusDuelsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusEconomy economy;
    private NexusDuels plugin;
    private DuelService service;
    private final AtomicLong clock = new AtomicLong(System.currentTimeMillis());

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = MockBukkit.load(NexusEconomy.class);
        plugin = MockBukkit.load(NexusDuels.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        settle();
        plugin.settingsFile().set("match.countdown-seconds", 2);
        plugin.settingsFile().set("match.request-gap-seconds", 0);
        service = plugin.service();
        service.update(DuelSettings.from(plugin.settingsFile()));
        service.useClock(clock::get);
        addArena("a1", 0);
        addArena("a2", 100);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void addArena(String id, int x) {
        service.putArena(new Arena(id, id, new StoredLocation("world", x + 10, 64, 0, 0, 0), new StoredLocation("world", x + 20, 64, 0, 180, 0), new StoredLocation("world", x + 15, 70, 5, 0, 0)));
    }

    private void settle() {
        for (int i = 0; i < 6; i++) {
            assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(2);
            try {
                Thread.sleep(25); // the money journal settles on its own thread
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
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

    private PlayerMock join(String name, double wallet, int address) {
        PlayerMock p = new PlayerMock(server, name, UUID.nameUUIDFromBytes(name.getBytes()));
        p.setAddress(new InetSocketAddress("10.0.0." + address, 25565));
        server.addPlayer(p);
        settle();
        economy.ledger().set(p.getUniqueId(), name, dev.nexus.economy.Money.fromDouble(wallet, 2), dev.nexus.economy.TxType.ADMIN_SET, dev.nexus.economy.Ledger.Cause.NONE);
        return p;
    }

    private double wallet(PlayerMock p) {
        return core.economy().getBalance(p);
    }

    private Match start(PlayerMock a, PlayerMock b, double wager, int best) {
        assertEquals(DuelService.Result.OK, service.challenge(a, b, wager, best));
        assertEquals(DuelService.Result.OK, result(service.accept(b)));
        Match m = service.matchOf(a.getUniqueId());
        assertNotNull(m);
        return m;
    }

    private void fight(Match m) {
        for (int i = 0; i < 5; i++) {
            service.tick();
        }
        assertEquals(Match.Phase.FIGHTING, m.phase());
    }

    private void hit(PlayerMock victim) {
        EntityDamageEvent e = new EntityDamageEvent(victim, EntityDamageEvent.DamageCause.CUSTOM, DamageSource.builder(DamageType.GENERIC).build(), 1000);
        server.getPluginManager().callEvent(e);
        assertTrue(e.isCancelled(), "a lethal hit is turned into the end of the round");
        settle();
    }

    private DuelStore.Rating rating(PlayerMock p) {
        return result(service.store().ratingOf(p.getUniqueId(), 1000));
    }

    // ---- rating math ----

    @Test
    void eloIsSymmetricAndFavoursTheUnderdog() {
        assertEquals(16, Elo.delta(1000, 1000, 32));
        assertTrue(Elo.delta(900, 1100, 32) > Elo.delta(1100, 900, 32));
        assertTrue(Elo.delta(2000, 0, 32) >= 1);
        assertEquals(0.5, Elo.expected(1000, 1000), 1e-9);
    }

    // ---- challenges ----

    @Test
    void challengeChecks() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        assertEquals(DuelService.Result.SELF, service.challenge(a, a, 0, 1));
        assertEquals(DuelService.Result.BEST_OF, service.challenge(a, b, 0, 2));
        assertEquals(DuelService.Result.BEST_OF, service.challenge(a, b, 0, 9));
        assertEquals(DuelService.Result.WAGER_RANGE, service.challenge(a, b, 1, 1));
        assertEquals(DuelService.Result.NO_FUNDS, service.challenge(a, b, 5000, 1));
        assertEquals(DuelService.Result.OK, service.challenge(a, b, 50, 3));
        assertNotNull(service.challengeFor(b.getUniqueId()));
        assertTrue(service.deny(b));
        assertNull(service.challengeFor(b.getUniqueId()));
    }

    @Test
    void challengesExpire() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        service.challenge(a, b, 0, 1);
        clock.addAndGet(61_000);
        assertNull(service.challengeFor(b.getUniqueId()));
        assertEquals(DuelService.Result.NO_REQUEST, result(service.accept(b)));
    }

    @Test
    void noArenaNoDuel() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        service.arenas().forEach(x -> service.removeArena(x.id()));
        assertEquals(DuelService.Result.NO_ARENA, service.challenge(a, b, 0, 1));
    }

    // ---- a plain match ----

    @Test
    void matchFreezesThenFightsAndTheWinnerGainsRating() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        Match m = start(a, b, 0, 1);
        assertEquals(Match.Phase.COUNTDOWN, m.phase());
        assertEquals(m.arena().first().x(), a.getLocation().getX(), 0.01);
        assertEquals(m.arena().second().x(), b.getLocation().getX(), 0.01);
        assertTrue(service.busy(a.getUniqueId()));
        fight(m);
        hit(b);
        assertNull(service.matchOf(a.getUniqueId()));
        assertEquals(1016, rating(a).rating());
        assertEquals(984, rating(b).rating());
        assertEquals(1, rating(a).wins());
        assertEquals(1, rating(b).losses());
        assertEquals(1, rating(a).streak());
    }

    @Test
    void countdownBlocksDamage() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        Match m = start(a, b, 0, 1);
        EntityDamageEvent e = new EntityDamageEvent(b, EntityDamageEvent.DamageCause.CUSTOM, DamageSource.builder(DamageType.GENERIC).build(), 2);
        server.getPluginManager().callEvent(e);
        assertTrue(e.isCancelled());
        assertEquals(Match.Phase.COUNTDOWN, m.phase());
    }

    @Test
    void bestOfThreeNeedsTwoWins() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        Match m = start(a, b, 0, 3);
        fight(m);
        hit(b);
        assertNotNull(service.matchOf(a.getUniqueId()), "one round is not enough");
        assertEquals(1, m.wins(a.getUniqueId()));
        assertEquals(Match.Phase.COUNTDOWN, m.phase());
        fight(m);
        hit(a);
        fight(m);
        hit(b);
        assertNull(service.matchOf(a.getUniqueId()));
        assertEquals(2, m.wins(a.getUniqueId()));
        assertEquals(1, rating(a).wins());
    }

    @Test
    void outsidersCannotHurtDuelistsAndDuelistsCannotHurtOutsiders() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        PlayerMock c = join("Cy", 1000, 3);
        Match m = start(a, b, 0, 1);
        fight(m);
        var out = new org.bukkit.event.entity.EntityDamageByEntityEvent(c, a, EntityDamageEvent.DamageCause.ENTITY_ATTACK, DamageSource.builder(DamageType.PLAYER_ATTACK).build(), 3);
        server.getPluginManager().callEvent(out);
        assertTrue(out.isCancelled());
        var in = new org.bukkit.event.entity.EntityDamageByEntityEvent(a, c, EntityDamageEvent.DamageCause.ENTITY_ATTACK, DamageSource.builder(DamageType.PLAYER_ATTACK).build(), 3);
        server.getPluginManager().callEvent(in);
        assertTrue(in.isCancelled());
    }

    @Test
    void quittingForfeits() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        Match m = start(a, b, 0, 1);
        fight(m);
        b.disconnect();
        settle();
        assertNull(service.matchOf(a.getUniqueId()));
        assertEquals(1016, rating(a).rating());
        assertEquals(984, rating(b).rating());
    }

    @Test
    void timeLimitIsADrawWithoutRatingChange() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        Match m = start(a, b, 0, 1);
        fight(m);
        clock.addAndGet(601_000);
        service.tick();
        settle();
        assertNull(service.matchOf(a.getUniqueId()));
        assertEquals(1000, rating(a).rating());
        assertEquals(0, rating(a).wins());
    }

    @Test
    void finishingTwiceChangesNothingTwice() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        Match m = start(a, b, 0, 1);
        fight(m);
        service.finish(m, a.getUniqueId(), "test");
        service.finish(m, a.getUniqueId(), "test");
        settle();
        assertEquals(1016, rating(a).rating());
        assertEquals(1, rating(a).wins());
    }

    @Test
    void sameAddressAndPairCapKeepMatchesFriendly() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 1);
        Match m = start(a, b, 0, 1);
        assertFalse(m.ranked(), "same address is never ranked");
        fight(m);
        hit(b);
        assertEquals(1000, rating(a).rating());

        PlayerMock c = join("Cy", 1000, 3);
        PlayerMock d = join("Dee", 1000, 4);
        for (int i = 0; i < 3; i++) {
            Match r = start(c, d, 0, 1);
            assertTrue(r.ranked(), "match " + i);
            fight(r);
            hit(d);
        }
        Match fourth = start(c, d, 0, 1);
        assertFalse(fourth.ranked(), "the daily cap for one pair is three");
    }

    // ---- wagers ----

    @Test
    void wagerGoesToEscrowAndThePotToTheWinnerMinusTax() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        Match m = start(a, b, 100, 1);
        assertEquals(900, wallet(a), 0.001);
        assertEquals(900, wallet(b), 0.001);
        assertEquals(200, core.economy().getBalance(plugin.getServer().getOfflinePlayer(DuelService.ESCROW)), 0.001);
        fight(m);
        hit(b);
        assertEquals(1090, wallet(a), 0.001, "pot 200 minus 5% tax");
        assertEquals(900, wallet(b), 0.001);
        assertEquals(0, core.economy().getBalance(plugin.getServer().getOfflinePlayer(DuelService.ESCROW)), 0.001);
    }

    @Test
    void drawReturnsBothStakes() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        Match m = start(a, b, 100, 1);
        fight(m);
        clock.addAndGet(601_000);
        service.tick();
        settle();
        assertEquals(1000, wallet(a), 0.001);
        assertEquals(1000, wallet(b), 0.001);
        assertEquals(0, core.economy().getBalance(plugin.getServer().getOfflinePlayer(DuelService.ESCROW)), 0.001);
    }

    @Test
    void forfeitPaysTheOpponent() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        Match m = start(a, b, 100, 1);
        fight(m);
        a.disconnect();
        settle();
        assertEquals(1090, wallet(b), 0.001);
    }

    @Test
    void settlingTwiceNeverPaysTwice() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        Match m = start(a, b, 100, 1);
        fight(m);
        service.finish(m, a.getUniqueId(), "x");
        service.finish(m, b.getUniqueId(), "x");
        settle();
        assertEquals(1090, wallet(a), 0.001);
        assertEquals(900, wallet(b), 0.001);
    }

    @Test
    void wagerNeedsMoneyOnBothSides() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 10, 2);
        assertEquals(DuelService.Result.OK, service.challenge(a, b, 100, 1));
        assertEquals(DuelService.Result.NO_FUNDS, result(service.accept(b)));
        assertNull(service.matchOf(a.getUniqueId()));
        assertEquals(1000, wallet(a), 0.001);
    }

    @Test
    void restartWithAMatchInTheStoreRefundsTheStakes() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        Match m = start(a, b, 100, 1);
        fight(m);
        // the server dies: a new service starts with nothing in memory but the stored match
        DuelService fresh = new DuelService(plugin, core, service.store(), plugin.messages(), DuelSettings.from(plugin.settingsFile()), clock::get);
        assertEquals(1, fresh.recover());
        settle();
        assertEquals(1000, wallet(a), 0.001);
        assertEquals(1000, wallet(b), 0.001);
        assertEquals(0, core.economy().getBalance(plugin.getServer().getOfflinePlayer(DuelService.ESCROW)), 0.001);
        assertEquals(0, fresh.recover(), "second start finds nothing left");
    }

    @Test
    void crashedPlayersAreSentBackAtTheNextJoin() throws Exception {
        PlayerMock a = join("Alex", 1000, 1);
        a.teleport(new Location(server.getWorld("world"), 5, 65, 5));
        service.store().saveReturnAsync(new DuelStore.Return(a.getUniqueId(), new StoredLocation("world", 5, 65, 5, 0, 0), "SURVIVAL")).join();
        a.teleport(new Location(server.getWorld("world"), 500, 64, 500));
        a.setGameMode(GameMode.SPECTATOR);
        assertTrue(result(service.restore(a)));
        assertEquals(5, a.getLocation().getX(), 0.01);
        assertEquals(GameMode.SURVIVAL, a.getGameMode());
        assertTrue(service.store().returnOfNow(a.getUniqueId()).isEmpty());
    }

    // ---- spectators, commands, menus ----

    @Test
    void spectatorsWatchAndReturn() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        PlayerMock c = join("Cy", 1000, 3);
        c.teleport(new Location(server.getWorld("world"), 3, 65, 3));
        Match m = start(a, b, 0, 1);
        assertEquals(DuelService.Result.OK, service.spectate(c, a));
        settle();
        assertEquals(GameMode.SPECTATOR, c.getGameMode());
        assertTrue(m.spectators().contains(c.getUniqueId()));
        fight(m);
        hit(b);
        settle();
        assertEquals(GameMode.SURVIVAL, c.getGameMode());
        assertEquals(3, c.getLocation().getX(), 0.01);
    }

    @Test
    void commandsAreBlockedInsideTheArena() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        Match m = start(a, b, 0, 1);
        var e = new org.bukkit.event.player.PlayerCommandPreprocessEvent(a, "/home base");
        server.getPluginManager().callEvent(e);
        assertTrue(e.isCancelled());
        var ok = new org.bukkit.event.player.PlayerCommandPreprocessEvent(a, "/duel stats");
        server.getPluginManager().callEvent(ok);
        assertFalse(ok.isCancelled());
    }

    @Test
    void chatCommandsChallengeAndAccept() {
        PlayerMock a = join("Alex", 1000, 1);
        PlayerMock b = join("Bea", 1000, 2);
        plugin.service().putArena(new Arena("c1", "c1", new StoredLocation("world", 10, 64, 0, 0, 0), new StoredLocation("world", 20, 64, 0, 0, 0), new StoredLocation("world", 15, 70, 5, 0, 0)));
        a.performCommand("duel Bea 50 3");
        settle();
        assertNotNull(plugin.service().challengeFor(b.getUniqueId()));
        b.performCommand("duel accept");
        for (int i = 0; i < 100 && plugin.service().matchOf(a.getUniqueId()) == null; i++) {
            settle();
        }
        Match m = plugin.service().matchOf(a.getUniqueId());
        assertNotNull(m);
        assertEquals(3, m.bestOf());
        assertEquals(5000, m.wagerCents());
    }

    @Test
    void arenaCommandsSavePointsAndKeepIncompleteArenasOut() {
        PlayerMock admin = join("Admin", 0, 9);
        admin.addAttachment(plugin, "nexusduels.admin", true);
        admin.performCommand("duel arena create pit");
        admin.performCommand("duel arena set pit first");
        settle();
        var arena = plugin.service().arenas().stream().filter(x -> x.id().equals("pit")).findFirst().orElseThrow();
        assertFalse(arena.complete());
        admin.performCommand("duel arena set pit second");
        admin.performCommand("duel arena set pit spectate");
        settle();
        arena = plugin.service().arenas().stream().filter(x -> x.id().equals("pit")).findFirst().orElseThrow();
        assertTrue(arena.complete());
        assertNotNull(plugin.arenasFile().getSection("arenas.pit"));
    }

    @Test
    void menusOpen() {
        PlayerMock a = join("Alex", 1000, 1);
        new DuelsMenu(plugin, new DuelStore.Rating(a.getUniqueId(), "Alex", 1000, 0, 0, 0, 0)).open(a);
        assertNotNull(a.getOpenInventory());
        new LadderMenu(plugin, java.util.List.of(new DuelStore.Rating(a.getUniqueId(), "Alex", 1100, 3, 1, 2, 2)), null).open(a);
        assertNotNull(a.getOpenInventory().getTopInventory());
    }
}
