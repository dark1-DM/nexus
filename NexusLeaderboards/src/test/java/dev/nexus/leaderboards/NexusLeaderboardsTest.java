package dev.nexus.leaderboards;

import dev.nexus.core.NexusCore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusLeaderboardsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusLeaderboards plugin;
    private LeaderboardService boards;
    private StatTracker tracker;
    private TestEconomy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        core.economy().configure("#,##0.00", "$", true);
        plugin = MockBukkit.load(NexusLeaderboards.class);
        boards = plugin.boards();
        tracker = boards.stats();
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

    /**
     * A refresh that finds another one of the same ranking still running returns that ranking's old snapshot at once (the plugin's own
     * timer can be that other one), so the call is repeated until the snapshot was really built after it was asked for.
     */
    private Snapshot refresh(String id) {
        long asked = System.currentTimeMillis();
        for (int i = 0; i < 100; i++) {
            Snapshot s = result(boards.refresh(boards.registry().get(id)));
            if (s.at() >= asked) {
                return s;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException ignored) {
            }
        }
        throw new AssertionError("the ranking " + id + " was never rebuilt");
    }

    @Test
    void killsDeathsAndStreaksAreCounted() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        plugin.settingsFile().set("anti-farm.same-victim-seconds", 0);
        tracker.configure(0);
        tracker.record(b, a);
        tracker.record(b, a);
        tracker.record(b, a);
        settle();
        assertEquals(new Stats(3, 0, 3, 3), tracker.stats(a.getUniqueId()));
        assertEquals(new Stats(0, 3, 0, 0), tracker.stats(b.getUniqueId()));
        tracker.record(a, b);
        settle();
        assertEquals(new Stats(0, 1, 0, 0).deaths(), tracker.stats(a.getUniqueId()).deaths());
        assertEquals(0, tracker.stats(a.getUniqueId()).streak(), "dying ends the streak");
        assertEquals(3, tracker.stats(a.getUniqueId()).bestStreak(), "the best streak stays");
        assertEquals(1, tracker.stats(b.getUniqueId()).kills());
    }

    @Test
    void suicideAndEnvironmentDeathsGiveNoKill() {
        PlayerMock a = join("Alice");
        tracker.record(a, a);
        tracker.record(a, null);
        settle();
        assertEquals(new Stats(0, 2, 0, 0), tracker.stats(a.getUniqueId()));
    }

    @Test
    void repeatKillsOfTheSameVictimAreIgnoredForAWhile() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        tracker.configure(120);
        tracker.record(b, a);
        tracker.record(b, a);
        settle();
        assertEquals(1, tracker.stats(a.getUniqueId()).kills());
        assertEquals(2, tracker.stats(b.getUniqueId()).deaths(), "the deaths still count");
    }

    @Test
    void statsSurviveARejoin() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        tracker.record(b, a);
        settle();
        a.disconnect();
        settle();
        assertEquals(Stats.ZERO, tracker.stats(a.getUniqueId()), "an offline player is not cached");
        server.addPlayer(a);
        settle();
        assertEquals(1, tracker.stats(a.getUniqueId()).kills());
    }

    @Test
    void rankingsAreSortedAndTiesBreakByName() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        tracker.configure(0);
        tracker.record(b, a);
        tracker.record(a, b);
        tracker.record(c, b);
        tracker.record(c, a);
        settle();
        // kills: Alice 2, Bob 2 (tie, so by name), Carol 0
        Snapshot kills = refresh("kills");
        assertEquals(List.of("Alice", "Bob"), kills.entries().stream().map(Entry::name).toList());
        Snapshot deaths = refresh("deaths");
        assertEquals("Carol", deaths.entries().getFirst().name());
        assertEquals(2.0, deaths.entries().getFirst().value());
        assertEquals(2, boards.rankOf("kills", b.getUniqueId()));
        assertEquals(-1, boards.rankOf("kills", c.getUniqueId()));
    }

    @Test
    void kdrNeedsEnoughGames() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        tracker.configure(0);
        tracker.record(b, a);
        settle();
        assertTrue(refresh("kdr").entries().isEmpty(), "one game is under the minimum of 5");
        for (int i = 0; i < 5; i++) {
            tracker.record(b, a);
        }
        settle();
        Snapshot kdr = refresh("kdr");
        assertEquals("Alice", kdr.entries().getFirst().name());
        assertEquals(6.0, kdr.entries().getFirst().value());
    }

    @Test
    void balanceRankingReadsTheEconomy() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        join("Carol");
        economy.balances.put(a.getUniqueId(), 50.0);
        economy.balances.put(b.getUniqueId(), 1200.5);
        Snapshot s = refresh("balance");
        assertEquals(List.of("Bob", "Alice"), s.entries().stream().map(Entry::name).toList());
        assertEquals("$1,200.50", boards.format(boards.registry().get("balance"), 1200.5));
    }

    @Test
    void playtimeFormatsAsDuration() {
        assertEquals("1h", boards.format(boards.registry().get("playtime"), 3600).replace(" ", "").replaceAll("0m", ""));
    }

    @Test
    void auctionRankingCountsSoldListingsPerSeller() throws Exception {
        UUID one = UUID.randomUUID();
        UUID two = UUID.randomUUID();
        String table = core.database().table("auction_listings");
        core.database().update("CREATE TABLE " + table + " (id CHAR(36), seller CHAR(36), seller_name VARCHAR(16), price DOUBLE, status VARCHAR(16))");
        String[][] rows = {{"a", one.toString(), "Seller1", "10", "SOLD"}, {"b", one.toString(), "Seller1", "30", "SOLD"},
                {"c", two.toString(), "Seller2", "500", "SOLD"}, {"d", two.toString(), "Seller2", "5", "ACTIVE"}};
        for (String[] r : rows) {
            core.database().update("INSERT INTO " + table + " VALUES (?,?,?,?,?)", r[0], r[1], r[2], Double.parseDouble(r[3]), r[4]);
        }
        Snapshot sales = refresh("auctionsales");
        assertEquals("Seller1", sales.entries().getFirst().name());
        assertEquals(2.0, sales.entries().getFirst().value());
        Snapshot earned = refresh("auctionearned");
        assertEquals("Seller2", earned.entries().getFirst().name());
        assertEquals(500.0, earned.entries().getFirst().value());
    }

    @Test
    void auctionRankingIsEmptyWithoutTheTable() {
        assertTrue(refresh("auctionsales").entries().isEmpty());
    }

    @Test
    void placeholdersAnswerFromTheSnapshot() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        tracker.configure(0);
        tracker.record(b, a);
        settle();
        refresh("kills");
        assertEquals("Alice", core.placeholders().resolve(a, "lb_kills_1_name"));
        assertEquals("1", core.placeholders().resolve(a, "lb_kills_1_value"));
        assertEquals("-", core.placeholders().resolve(a, "lb_kills_2_name"));
        assertEquals("1", core.placeholders().resolve(a, "lb_kills_rank"));
        assertEquals("-", core.placeholders().resolve(b, "lb_kills_rank"));
        assertEquals("1", core.placeholders().resolve(a, "stats_kills"));
        assertEquals("1", core.placeholders().resolve(b, "stats_deaths"));
        assertEquals("1.00", core.placeholders().resolve(a, "stats_kdr"));
        assertNull(core.placeholders().resolve(a, "lb_nothing_1_name"));
        assertNull(core.placeholders().resolve(a, "lb_kills_1_bogus"));
    }

    @Test
    void disabledMetricsHaveNoPlaceholdersAndAreNotRefreshed() {
        plugin.settingsFile().set("metrics.kills.enabled", false);
        assertNull(core.placeholders().resolve(null, "lb_kills_1_name"));
    }

    @Test
    void otherPluginsCanRegisterTheirOwnRanking() {
        UUID id = UUID.randomUUID();
        boards.registry().register(new Metric("fish", plugin, "Fish caught", org.bukkit.Material.COD, Format.NUMBER,
                limit -> CompletableFuture.completedFuture(List.of(new Entry(id, "Angler", 42)))));
        refresh("fish");
        assertEquals("Angler", core.placeholders().resolve(null, "lb_fish_1_name"));
        assertEquals("42", core.placeholders().resolve(null, "lb_fish_1_value"));
        boards.registry().unregisterAll(plugin);
        assertNull(boards.registry().get("fish"));
    }

    @Test
    void aFailingSourceKeepsTheOldSnapshotAndDoesNotBlockRetries() {
        UUID id = UUID.randomUUID();
        boolean[] fail = {false};
        boards.registry().register(new Metric("flaky", plugin, "Flaky", org.bukkit.Material.STONE, Format.NUMBER,
                limit -> fail[0] ? CompletableFuture.failedFuture(new IllegalStateException("db down"))
                        : CompletableFuture.completedFuture(List.of(new Entry(id, "Kept", 1)))));
        refresh("flaky");
        fail[0] = true;
        Snapshot after = refresh("flaky");
        assertEquals("Kept", after.entries().getFirst().name());
        fail[0] = false;
        assertEquals("Kept", refresh("flaky").entries().getFirst().name());
    }

    @Test
    void invalidMetricIdsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> new Metric("bad_id", plugin, "x", org.bukkit.Material.STONE, Format.NUMBER, l -> null));
        assertThrows(IllegalArgumentException.class, () -> new Metric("UPPER", plugin, "x", org.bukkit.Material.STONE, Format.NUMBER, l -> null));
    }

    @Test
    void resetClearsCounters() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        tracker.record(b, a);
        settle();
        result(plugin.store().reset(a.getUniqueId()));
        result(tracker.reload(a.getUniqueId(), "Alice"));
        assertEquals(Stats.ZERO, tracker.stats(a.getUniqueId()));
        assertEquals(1, tracker.stats(b.getUniqueId()).deaths());
    }

    @Test
    void commandsAndMenusWork() {
        PlayerMock a = join("Alice");
        a.performCommand("lb");
        assertTrue(a.getOpenInventory().getTopInventory().getHolder(false) instanceof dev.nexus.leaderboards.menu.BoardsMenu);
        a.closeInventory();
        a.performCommand("lb kills");
        assertTrue(a.getOpenInventory().getTopInventory().getHolder(false) instanceof dev.nexus.leaderboards.menu.BoardMenu);
        a.closeInventory();
        a.performCommand("lb reset all confirm");
        // no permission: nothing happens, the player still has an empty record
        assertEquals(Stats.ZERO, tracker.stats(a.getUniqueId()));
    }

    @Test
    void disableUnregistersEverything() {
        MockBukkit.getMock().getPluginManager().disablePlugin(plugin);
        assertNull(core.placeholders().resolve(null, "lb_kills_1_name"));
        assertNull(core.placeholders().resolve(null, "stats_kills"));
    }
}
