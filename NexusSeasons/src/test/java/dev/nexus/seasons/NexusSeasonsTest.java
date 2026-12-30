package dev.nexus.seasons;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class NexusSeasonsTest {

    static final long DAY = 24L * 60 * 60 * 1000;
    static final long T0 = 1_700_000_000_000L;

    private ServerMock server;
    private NexusCore core;
    private NexusSeasons plugin;
    private SeasonRepository repo;
    private AtomicLong clock;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusSeasons.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        repo = new SeasonRepository(core.database());
        repo.save("global", T0);
        clock = new AtomicLong(T0);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private SeasonService fresh(double random) {
        return new SeasonService(plugin, repo, plugin.service().settings(), clock::get, w -> 0L, () -> random);
    }

    private static String plain(Component c) {
        return TextFormatter.plain(c);
    }

    @Test
    void theCalendarFollowsTheEpochDeterministically() {
        SeasonService s = fresh(0.5);
        assertEquals("spring", s.current("world").orElseThrow().id());
        assertEquals(1, s.dayOfSeason("world"));
        assertEquals(7, s.daysLeft("world"));
        clock.addAndGet(6 * DAY + DAY / 2);
        assertEquals("spring", s.current("world").orElseThrow().id());
        assertEquals(7, s.dayOfSeason("world"));
        clock.addAndGet(DAY);
        assertEquals("summer", s.current("world").orElseThrow().id());
        clock.set(T0 + 7 * 4 * DAY);
        assertEquals("spring", s.current("world").orElseThrow().id(), "the cycle wraps after winter");
        clock.set(T0 + 7 * 3 * DAY + DAY);
        assertEquals("winter", s.current("world").orElseThrow().id());
    }

    @Test
    void sevenDaysAreSevenTimesTwentyFourHoursNoMatterTheLocalTimeZone() {
        SeasonService s = fresh(0.5);
        var saved = java.util.TimeZone.getDefault();
        try {
            for (String zone : List.of("Europe/Amsterdam", "America/New_York", "Pacific/Auckland")) {
                java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone(zone));
                clock.set(T0 + 7 * DAY - 1);
                assertEquals("spring", s.current("world").orElseThrow().id(), zone);
                clock.set(T0 + 7 * DAY);
                assertEquals("summer", s.current("world").orElseThrow().id(), zone);
            }
        } finally {
            java.util.TimeZone.setDefault(saved);
        }
    }

    @Test
    void worldsWithoutSeasonsHaveNone() {
        SeasonService s = fresh(0.5);
        assertTrue(s.current("nether").isEmpty());
        assertEquals(1.0, s.modifier("nether", "crop-growth"));
    }

    @Test
    void modifiersComeFromTheCurrentSeason() {
        SeasonService s = fresh(0.5);
        assertEquals(1.2, s.modifier("world", "crop-growth"));
        assertEquals(1.0, s.modifier("world", "no-such-modifier"));
        clock.addAndGet(7 * 3 * DAY);
        assertEquals(0.5, s.modifier("world", "crop-growth"));
    }

    @Test
    void setAndSkipMoveTheCalendarAndAnotherServerAgrees() {
        SeasonService a = fresh(0.5);
        assertTrue(a.set("world", "autumn"));
        assertEquals("autumn", a.current("world").orElseThrow().id());
        assertEquals(1, a.dayOfSeason("world"));
        assertFalse(a.set("world", "monsoon"));
        // a second server with its own cache starts from the shared database row
        SeasonService b = fresh(0.5);
        assertEquals("autumn", b.current("world").orElseThrow().id());
        assertEquals("winter", a.skip("world").id());
        b.refreshFromDatabase();
        assertEquals("winter", b.current("world").orElseThrow().id(), "the other server picks up the change");
        assertEquals(a.dayOfSeason("world"), b.dayOfSeason("world"));
    }

    @Test
    void upcomingListsTheNextSeasonsWithDaysUntil() {
        SeasonService s = fresh(0.5);
        clock.addAndGet(2 * DAY);
        var up = s.upcoming("world", 3);
        assertEquals("spring", up.get(0).getKey().id());
        assertEquals(-2L, up.get(0).getValue());
        assertEquals("summer", up.get(1).getKey().id());
        assertEquals(5L, up.get(1).getValue());
        assertEquals("autumn", up.get(2).getKey().id());
        assertEquals(12L, up.get(2).getValue());
    }

    public static final class Catcher implements Listener {
        final List<SeasonChangeEvent> events = new ArrayList<>();

        @EventHandler
        public void on(SeasonChangeEvent e) {
            events.add(e);
        }
    }

    @Test
    void changeEventFiresOncePerChange() {
        Catcher c = new Catcher();
        server.getPluginManager().registerEvents(c, plugin);
        SeasonService s = fresh(0.5);
        s.check(); // first sight: from == null
        assertEquals(1, c.events.size());
        assertNull(c.events.get(0).from());
        s.check();
        assertEquals(1, c.events.size(), "nothing changed");
        clock.addAndGet(7 * DAY);
        s.check();
        assertEquals(2, c.events.size());
        assertEquals("spring", c.events.get(1).from().id());
        assertEquals("summer", c.events.get(1).to().id());
    }

    @Test
    void rainBiasBelowOneCancelsSomeRain() {
        // summer has rain-bias 0.6
        clock.set(T0 + 7 * DAY);
        var world = server.getWorld("world");
        WeatherChangeEvent cancelled = new WeatherChangeEvent(world, true);
        fresh(0.9).onWeather(cancelled);
        assertTrue(cancelled.isCancelled(), "random 0.9 > bias 0.6: rain is cancelled");
        WeatherChangeEvent kept = new WeatherChangeEvent(world, true);
        fresh(0.3).onWeather(kept);
        assertFalse(kept.isCancelled());
        WeatherChangeEvent clear = new WeatherChangeEvent(world, false);
        fresh(0.99).onWeather(clear);
        assertFalse(clear.isCancelled(), "clearing is never cancelled");
    }

    @Test
    void worldTimeModeCountsMinecraftDays() throws Exception {
        plugin.settingsFile().set("calendar.mode", "world");
        plugin.settingsFile().save();
        plugin.reload();
        AtomicLong ticks = new AtomicLong(0);
        SeasonService s = new SeasonService(plugin, repo, plugin.service().settings(), clock::get, w -> ticks.get(), () -> 0.5);
        assertEquals("spring", s.current("world").orElseThrow().id());
        ticks.set(24_000L * 7);
        assertEquals("summer", s.current("world").orElseThrow().id());
        ticks.set(24_000L * 7 - 1);
        assertEquals("spring", s.current("world").orElseThrow().id());
    }

    @Test
    void commandsShowSetAndAreProtected() {
        PlayerMock op = server.addPlayer("Admin");
        op.setOp(true);
        PlayerMock p = server.addPlayer("Steve");
        p.addAttachment(plugin, "nexusseasons.admin.set", false);
        p.performCommand("season info");
        assertNotNull(p.nextComponentMessage());
        // The plugin runs on the real clock, so today may already be winter: start from a known season.
        plugin.service().set("world", "spring");
        p.performCommand("season set winter");
        assertEquals("spring", plugin.service().current("world").orElseThrow().id(), "players cannot set the season");
        op.performCommand("season set winter");
        assertEquals("winter", plugin.service().current("world").orElseThrow().id());
        assertTrue(core.audit() != null);
        drain(op);
        op.performCommand("season set monsoon");
        assertTrue(drain(op).contains("no season called monsoon"));
    }

    private static String drain(PlayerMock p) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = p.nextComponentMessage()) != null) {
            sb.append(plain(c)).append('\n');
        }
        return sb.toString();
    }

    @Test
    void menuShowsTheCurrentAndNextSeasons() {
        plugin.service().set("world", "spring");
        PlayerMock p = server.addPlayer("Steve");
        p.performCommand("season calendar");
        Inventory inv = p.getOpenInventory().getTopInventory();
        StringBuilder names = new StringBuilder();
        for (ItemStack item : inv.getContents()) {
            if (item != null && item.getItemMeta() != null && item.getItemMeta().displayName() != null) {
                names.append(plain(item.getItemMeta().displayName())).append('|');
            }
        }
        assertTrue(names.toString().contains("Spring"), names.toString());
        assertTrue(names.toString().contains("Summer"), names.toString());
        assertFalse(names.toString().matches(".*<[a-z_]+>.*"), "no raw placeholders: " + names);
    }
}
