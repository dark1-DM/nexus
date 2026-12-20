package dev.nexus.rewards;

import dev.nexus.core.NexusCore;
import dev.nexus.core.checklist.ChecklistClaim;
import dev.nexus.core.checklist.ChecklistEntry;
import dev.nexus.core.checklist.ChecklistProvider;
import dev.nexus.rewards.checklist.DailyChecklist;
import dev.nexus.rewards.menu.ChecklistMenu;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.ServicePriority;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChecklistTest {

    private static final long DAY = 86_400_000L;

    private ServerMock server;
    private NexusCore core;
    private NexusRewards plugin;
    private TestEconomy economy;
    private final AtomicLong now = new AtomicLong();
    private Pending pending;

    /** A provider with a quest-like payout that refills on demand. */
    private static final class Pending implements ChecklistProvider {
        boolean ready;
        double money = 100;

        @Override
        public String id() {
            return "test";
        }

        @Override
        public int order() {
            return 50;
        }

        @Override
        public List<ChecklistEntry> entries(Player player) {
            return List.of(new ChecklistEntry("t", "Test quest", Material.BOOK,
                    ready ? ChecklistEntry.State.READY : ChecklistEntry.State.DONE, List.of(), money));
        }

        @Override
        public ChecklistClaim claimAll(Player player) {
            if (!ready) {
                return ChecklistClaim.NOTHING;
            }
            ready = false;
            return new ChecklistClaim(1, money);
        }
    }

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusRewards.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        now.set(LocalDate.of(2026, 1, 10).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
        plugin.rewards().setClock(now::get);
        pending = new Pending();
        server.getServicesManager().register(ChecklistProvider.class, pending, plugin, ServicePriority.Normal);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        for (int i = 0; i < 2; i++) {
            assertTrue(core.database().awaitQueued(5000));
            server.getScheduler().performTicks(2);
        }
        server.getScheduler().performTicks(80);
        return p;
    }

    @Test
    void claimAllCollectsEveryProviderAndTheDailyReward() throws Exception {
        PlayerMock p = join("Alice");
        pending.ready = true;
        DailyChecklist list = plugin.checklist();
        assertTrue(list.ready(p) >= 2, "daily reward and the test entry are ready");
        DailyChecklist.Outcome out = list.claimAll(p);
        assertTrue(out.claimed() >= 2);
        assertEquals(1, out.streak());
        assertEquals(0.0, out.bonus(), 0.001, "no bonus on the first day");
        assertEquals(0, list.ready(p));
        assertEquals(0, list.claimAll(p).claimed(), "a second press hands out nothing");
    }

    @Test
    void streakBonusGrowsPerDayAndBreaksAfterAMissedDay() throws Exception {
        PlayerMock p = join("Alice");
        assertEquals(0, plugin.checklist().percentFor(1), 0.001);
        assertEquals(5, plugin.checklist().percentFor(2), 0.001);
        assertEquals(50, plugin.checklist().percentFor(30), 0.001);

        pending.ready = true;
        plugin.checklist().claimAll(p);
        now.addAndGet(DAY);
        pending.ready = true;
        DailyChecklist.Outcome day2 = plugin.checklist().claimAll(p);
        assertEquals(2, day2.streak());
        assertEquals(5.0, day2.percent(), 0.001);
        assertEquals(5.0, day2.bonus(), 0.001, "5% of the 100 the test provider paid");

        now.addAndGet(3 * DAY);
        assertEquals(0, plugin.checklist().streak(p), "a missed day resets the streak");
        pending.ready = true;
        assertEquals(1, plugin.checklist().claimAll(p).streak());
    }

    @Test
    void fewerEntriesThanTheMinimumDoNotCountTowardTheStreak() throws Exception {
        PlayerMock p = join("Alice");
        plugin.settingsFile().set("checklist.streak-bonus.min-claimed", 50);
        pending.ready = true;
        DailyChecklist.Outcome out = plugin.checklist().claimAll(p);
        assertTrue(out.claimed() >= 1);
        assertEquals(0, plugin.checklist().streak(p));
    }

    @Test
    void commandsOpenTheChecklistAndTheCalendar() throws Exception {
        PlayerMock p = join("Alice");
        p.performCommand("rewards");
        assertInstanceOf(ChecklistMenu.class, p.getOpenInventory().getTopInventory().getHolder());
        p.closeInventory();
        p.performCommand("rewards menu");
        assertInstanceOf(dev.nexus.rewards.menu.RewardsMenu.class, p.getOpenInventory().getTopInventory().getHolder());
    }

    @Test
    void claimButtonInTheMenuPaysAndShowsEntries() throws Exception {
        PlayerMock p = join("Alice");
        pending.ready = true;
        p.performCommand("rewards today");
        var inv = p.getOpenInventory().getTopInventory();
        int claim = -1;
        int entries = 0;
        for (int i = 0; i < inv.getSize(); i++) {
            var item = inv.getItem(i);
            if (item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null) {
                continue;
            }
            String name = dev.nexus.core.message.TextFormatter.plain(item.getItemMeta().displayName());
            if (name.contains("Claim everything")) {
                claim = i;
            }
            if (name.contains("Test quest")) {
                entries++;
            }
        }
        assertEquals(1, entries, "the provider's entry is listed");
        assertTrue(claim >= 0, "claim button present");
        p.simulateInventoryClick(p.getOpenInventory(), org.bukkit.event.inventory.ClickType.LEFT, claim);
        assertEquals(0, plugin.checklist().ready(p));
        assertTrue(economy.balances.getOrDefault(p.getUniqueId(), 0.0) >= 100.0);
    }
}
