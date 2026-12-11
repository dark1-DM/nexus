package dev.nexus.analytics;

import dev.nexus.analytics.menu.AnalyticsMenu;
import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class NexusAnalyticsTest {

    private static final long DAY = 86_400_000L;

    private ServerMock server;
    private NexusCore core;
    private NexusAnalytics plugin;
    private AnalyticsService service;
    private AnalyticsStore store;
    private PlayerMock staff;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusAnalytics.class);
        service = plugin.service();
        store = service.store();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        staff = join("Staffer");
        staff.setOp(true);
        drain(staff);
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
        for (int i = 0; i < 8 && !f.isDone(); i++) {
            settle();
        }
        assertTrue(f.isDone());
        return f.join();
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        settle();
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

    private AnalyticsService clocked(AtomicLong clock, String zone) {
        plugin.settingsFile().set("zone", zone);
        plugin.settingsFile().save();
        return new AnalyticsService(plugin, store, AnalyticsSettings.from(plugin.settingsFile(), "test:1"), clock::get);
    }

    private long session(UUID p, long joined, long minutes, boolean first, String server) {
        long id = result(store.openSession(p, joined, first, false, server));
        result(store.closeSession(id, joined + minutes * 60_000L));
        return id;
    }

    // ------------------------------------------------------------------ sessions

    @Test
    void joinAndQuitMakeOneSession() {
        long before = System.currentTimeMillis();
        PlayerMock p = join("Alice");
        var open = result(store.sessionsOf(p.getUniqueId(), 5));
        assertEquals(1, open.size());
        assertTrue(open.get(0).first(), "never played before");
        assertTrue(open.get(0).joinedAt() >= before);
        p.disconnect();
        settle();
        settle();
        var closed = result(store.sessionsOf(p.getUniqueId(), 5));
        assertEquals(1, closed.size());
        assertTrue(closed.get(0).leftAt() >= closed.get(0).joinedAt());
        assertEquals(0, service.online() - 1, "only the staffer is still counted");
    }

    @Test
    void crashedSessionsEndWhenWeLastSawThem() {
        UUID p = UUID.randomUUID();
        long id = result(store.openSession(p, 1_000_000L, false, false, "test:1"));
        result(store.heartbeat(List.of(id), 1_300_000L));
        assertEquals(1, result(store.closeDangling("test:1")));
        var s = result(store.sessionsOf(p, 5)).get(0);
        assertEquals(1_300_000L, s.leftAt());
        assertEquals(0, result(store.closeDangling("test:1")), "nothing left to close");
    }

    @Test
    void otherServersSessionsAreLeftAlone() {
        UUID p = UUID.randomUUID();
        result(store.openSession(p, 1_000_000L, false, false, "beta:25565"));
        assertEquals(0, result(store.closeDangling("alpha:25565")));
    }

    // ------------------------------------------------------------------ report maths

    @Test
    void reportCountsPlayersPlaytimeAndPeak() {
        long now = Instant.parse("2025-12-10T12:00:00Z").toEpochMilli();
        AtomicLong clock = new AtomicLong(now);
        AnalyticsService s = clocked(clock, "UTC");
        long day = Instant.parse("2025-12-09T00:00:00Z").toEpochMilli();
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        session(a, day + 10 * 3_600_000L, 60, true, "alpha");
        session(b, day + 10 * 3_600_000L + 30 * 60_000L, 60, true, "beta");
        session(c, day + 10 * 3_600_000L + 45 * 60_000L, 30, false, "alpha");
        session(a, day + 15 * 3_600_000L, 20, false, "alpha");
        Report r = result(s.report(7));
        assertEquals(3, r.uniquePlayers());
        assertEquals(2, r.newPlayers());
        assertEquals(4, r.sessions());
        assertEquals(3, r.peakOnline(), "three overlap from 10:45 to 11:00");
        assertEquals((60 + 60 + 30 + 20) * 60_000L, r.totalPlaytimeMs());
        assertEquals(r.totalPlaytimeMs() / 4, r.avgSessionMs());
        assertEquals(7, r.daily().size());
        assertEquals(LocalDate.parse("2025-12-04"), r.daily().get(0).date());
        var d = r.daily().get(5);
        assertEquals(LocalDate.parse("2025-12-09"), d.date());
        assertEquals(3, d.active());
        assertEquals(2, d.fresh());
    }

    @Test
    void retentionLooksOnlyAtCohortsOldEnough() {
        long now = Instant.parse("2025-12-20T12:00:00Z").toEpochMilli();
        AnalyticsService s = clocked(new AtomicLong(now), "UTC");
        long d0 = Instant.parse("2025-12-10T18:00:00Z").toEpochMilli();
        UUID[] p = {UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID()};
        for (UUID u : p) {
            session(u, d0, 10, true, "alpha");
        }
        session(p[0], d0 + DAY, 10, false, "alpha");
        session(p[1], d0 + DAY, 10, false, "alpha");
        session(p[0], d0 + 7 * DAY, 10, false, "alpha");
        // a newcomer from yesterday: too young for day-7, and day 1 is today (still counted, nobody came)
        session(UUID.randomUUID(), d0 + 9 * DAY, 10, true, "alpha");
        Report r = result(s.report(14));
        // day-1 cohort: the four from d0 (d0+1 <= today) + the newcomer (d0+9 -> d0+10 = today): 2 of 5 came back
        assertEquals(40.0, r.retentionDay1(), 0.001);
        // day-7 cohort: only the four from d0: 1 of 4
        assertEquals(25.0, r.retentionDay7(), 0.001);
    }

    @Test
    void retentionIsNotAvailableWithoutACohort() {
        AnalyticsService s = clocked(new AtomicLong(Instant.parse("2025-12-20T12:00:00Z").toEpochMilli()), "UTC");
        Report r = result(s.report(7));
        assertEquals(-1, r.retentionDay1());
        assertEquals("n/a", Format.percent(r.retentionDay1()));
        assertEquals(0, r.sessions());
        assertEquals(0, r.avgSessionMs());
    }

    @Test
    void daysFollowTheConfiguredZone() {
        long now = Instant.parse("2025-12-10T12:00:00Z").toEpochMilli();
        UUID p = UUID.randomUUID();
        session(p, Instant.parse("2025-12-09T23:30:00Z").toEpochMilli(), 10, true, "alpha");
        Report utc = result(clocked(new AtomicLong(now), "UTC").report(3));
        Report ams = result(clocked(new AtomicLong(now), "Europe/Amsterdam").report(3));
        assertEquals(1, utc.daily().stream().filter(d -> d.date().equals(LocalDate.parse("2025-12-09"))).findFirst().orElseThrow().active());
        assertEquals(1, ams.daily().stream().filter(d -> d.date().equals(LocalDate.parse("2025-12-10"))).findFirst().orElseThrow().active(),
                "23:30 UTC is already the next day in Amsterdam");
        assertEquals(ZoneId.of("Europe/Amsterdam"), ZoneId.of("Europe/Amsterdam"));
    }

    // ------------------------------------------------------------------ counters and samples

    @Test
    void countersAddUpAcrossFlushes() {
        service.count("shop.sales");
        service.count("shop.sales", 4);
        service.count("quests.done", 2);
        assertEquals(2, result(service.flushCounters()));
        service.count("shop.sales");
        result(service.flushCounters());
        int day = service.dayOf(System.currentTimeMillis());
        var totals = result(store.counterTotals(day, day));
        assertEquals(6L, totals.get("shop.sales"));
        assertEquals(2L, totals.get("quests.done"));
        assertEquals("shop.sales", totals.keySet().iterator().next(), "biggest first");
    }

    @Test
    void counterNamesAreCapped() {
        plugin.settingsFile().set("max-counter-names", 10);
        plugin.settingsFile().save();
        plugin.reload();
        service = plugin.service();
        for (int i = 0; i < 50; i++) {
            service.count("spam." + i);
        }
        assertEquals(10, result(service.flushCounters()), "names past the cap are dropped");
        service.count("");
        service.count(null);
        service.count("x", 0);
        assertEquals(0, result(service.flushCounters()));
    }

    @Test
    void commandsAreCountedByNameNeverByArguments() {
        PlayerMock p = join("Alice");
        for (String c : List.of("/spawn", "/pay Bob 100", "/pay Carol 5", "/nexus:home secret place")) {
            server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerCommandPreprocessEvent(p, c));
        }
        result(service.flushCounters());
        int day = service.dayOf(System.currentTimeMillis());
        var totals = result(store.counterTotals(day, day));
        assertEquals(1L, totals.get("command.spawn"));
        assertEquals(2L, totals.get("command.pay"));
        assertEquals(1L, totals.get("command.home"), "plugin prefix is removed");
        assertTrue(totals.keySet().stream().noneMatch(k -> k.contains("Bob") || k.contains("secret") || k.contains("100")));
    }

    @Test
    void trackingCanBeSwitchedOff() {
        plugin.settingsFile().set("track.commands", false);
        plugin.settingsFile().save();
        plugin.reload();
        PlayerMock p = join("Alice");
        server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerCommandPreprocessEvent(p, "/spawn"));
        assertEquals(0, result(plugin.service().flushCounters()));
    }

    @Test
    void samplesFeedTheAverageTps() {
        long now = Instant.parse("2025-12-10T12:00:00Z").toEpochMilli();
        AtomicLong clock = new AtomicLong(now - 3_600_000L);
        AnalyticsService s = clocked(clock, "UTC");
        result(s.takeSample(5, 20.0, 500, 100));
        clock.set(now - 1_800_000L);
        result(s.takeSample(7, 18.0, 520, 120));
        clock.set(now - 900_000L);
        result(s.takeSample(7, 0, 520, 120)); // 0 = TPS not available, ignored
        clock.set(now);
        Report r = result(s.report(1));
        assertEquals(19.0, r.avgTps(), 0.001);
        assertEquals("n/a", Format.tps(0));
    }

    // ------------------------------------------------------------------ housekeeping

    @Test
    void oldRowsArePurgedAndAPlayerCanBeForgotten() {
        UUID old = UUID.randomUUID();
        UUID fresh = UUID.randomUUID();
        long now = System.currentTimeMillis();
        session(old, now - 200 * DAY, 10, false, "alpha");
        session(fresh, now - DAY, 10, false, "alpha");
        result(store.purge(now - 90 * DAY, service.dayOf(now - 90 * DAY)));
        assertTrue(result(store.sessionsOf(old, 5)).isEmpty());
        assertEquals(1, result(store.sessionsOf(fresh, 5)).size());
        assertEquals(1, result(store.forget(fresh)));
        assertTrue(result(store.sessionsOf(fresh, 5)).isEmpty());
    }

    // ------------------------------------------------------------------ commands and menu

    @Test
    void reportCommandPrintsTheNumbers() {
        join("Alice");
        server.dispatchCommand(staff, "analytics report 1");
        settle();
        settle();
        String out = drain(staff);
        assertTrue(out.contains("Last 1 day"), out);
        assertTrue(out.contains("Players:"), out);
        assertTrue(out.contains("Sessions:"), out);
    }

    @Test
    void exportWritesACsvFile() throws Exception {
        server.dispatchCommand(staff, "analytics export 3");
        for (int i = 0; i < 10; i++) {
            settle();
            Thread.sleep(20);
        }
        var dir = plugin.getDataFolder().toPath().resolve("exports");
        assertTrue(Files.isDirectory(dir));
        try (var files = Files.list(dir)) {
            var file = files.findFirst().orElseThrow();
            String text = Files.readString(file);
            assertTrue(text.startsWith("date,active_players,new_players,peak_online"), text);
            assertTrue(text.contains("counter,total"));
        }
    }

    @Test
    void dashboardOpensAndFillsIn() {
        join("Alice");
        server.dispatchCommand(staff, "analytics");
        AnalyticsMenu menu = null;
        for (int i = 0; i < 10 && (menu == null || !menu.loaded()); i++) {
            settle();
            menu = staff.getOpenInventory().getTopInventory().getHolder(false) instanceof AnalyticsMenu m ? m : null;
        }
        assertNotNull(menu);
        assertTrue(menu.loaded());
        var inv = staff.getOpenInventory().getTopInventory();
        boolean players = false;
        for (int i = 0; i < inv.getSize(); i++) {
            var it = inv.getItem(i);
            if (it != null && it.getItemMeta() != null && it.getItemMeta().displayName() != null
                    && TextFormatter.plain(it.getItemMeta().displayName()).contains("Players")) {
                players = true;
                String lore = String.join("|", it.getItemMeta().lore().stream().map(TextFormatter::plain).toList());
                assertTrue(lore.contains("Unique: 1") || lore.contains("Unique: 2"), lore);
                assertFalse(lore.contains("<"), "no raw placeholders: " + lore);
            }
        }
        assertTrue(players);
    }

    @Test
    void plainPlayersAreRefused() {
        PlayerMock p = join("Plain");
        server.dispatchCommand(p, "analytics");
        settle();
        assertTrue(drain(p).toLowerCase().contains("permission"));
        server.dispatchCommand(p, "analytics forget Alice");
        settle();
        assertTrue(drain(p).toLowerCase().contains("permission"));
    }
}
