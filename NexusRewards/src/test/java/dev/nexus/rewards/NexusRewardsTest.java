package dev.nexus.rewards;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.util.InventoryUtil;
import dev.nexus.rewards.menu.HistoryMenu;
import dev.nexus.rewards.menu.RewardListMenu;
import dev.nexus.rewards.menu.RewardsMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusRewardsTest {

    private static final long DAY = 86_400_000L;

    private ServerMock server;
    private NexusCore core;
    private NexusRewards plugin;
    private TestEconomy economy;
    private final AtomicLong now = new AtomicLong();
    private final AtomicLong playtimeSeconds = new AtomicLong();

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
        plugin.rewards().setPlaytime(p -> playtimeSeconds.get());
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        for (int i = 0; i < 2; i++) {
            org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(2);
        }
    }

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        settle();
        server.getScheduler().performTicks(80);
        drain(p);
        return p;
    }

    private PlayerMock joinFrom(String name, String ip) throws Exception {
        PlayerMock p = new PlayerMock(server, name);
        p.setAddress(new java.net.InetSocketAddress(java.net.InetAddress.getByName(ip), 25565));
        server.addPlayer(p);
        settle();
        server.getScheduler().performTicks(80);
        drain(p);
        return p;
    }

    private static String drain(PlayerMock player) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = player.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private String run(PlayerMock p, String command) throws Exception {
        p.performCommand(command);
        settle();
        return drain(p);
    }

    private static Inventory top(PlayerMock p) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        return inv != null ? inv : org.bukkit.Bukkit.createInventory(null, 9);
    }

    private static InventoryHolder holder(PlayerMock p) {
        return top(p).getHolder();
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null
                ? "" : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private void click(PlayerMock p, String text) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, i);
                server.getScheduler().performTicks(1);
                return;
            }
        }
        throw new AssertionError("no item named " + text);
    }

    private static int count(PlayerMock p, Material m) {
        return InventoryUtil.count(p.getInventory(), ItemStack.of(m));
    }

    private PlayerRewards data(PlayerMock p) {
        return plugin.rewards().data(p.getUniqueId());
    }

    @Test
    void dailyStreakContinuesAndResets() throws Exception {
        PlayerMock p = join("Alice");
        String out = run(p, "rewards claim");
        assertTrue(out.contains("You claimed Day 1") && out.contains("Streak: 1"), out);
        assertEquals(16, count(p, Material.BREAD));
        assertEquals(100.0, economy.balances.get(p.getUniqueId()), 0.001);
        assertTrue(run(p, "daily claim").contains("already claimed today's reward"));

        now.addAndGet(DAY);
        assertTrue(run(p, "rewards claim").contains("Day 2"));
        assertEquals(16, count(p, Material.IRON_INGOT));
        assertEquals(2, data(p).streak());

        // Late on the next calendar day still counts as consecutive.
        now.addAndGet(DAY + 10 * 3_600_000L);
        assertTrue(run(p, "rewards claim").contains("Day 3"));

        // Missing a whole day resets the streak.
        now.addAndGet(2 * DAY);
        assertTrue(run(p, "rewards claim").contains("Day 1"));
        assertEquals(1, data(p).streak());
        assertEquals(3, data(p).best());
        assertEquals(4, data(p).total());
    }

    @Test
    void milestoneAndCycle() throws Exception {
        PlayerMock p = join("Alice");
        p.setOp(true);
        run(p, "rewards setstreak Alice 6");
        assertEquals(6, plugin.rewards().currentStreak(data(p)), "set streak continues");
        String out = run(p, "rewards claim");
        assertTrue(out.contains("Day 7") && out.contains("Streak bonus"), out);
        assertEquals(5, count(p, Material.DIAMOND));
        assertEquals(1, count(p, Material.GOLDEN_APPLE));
        now.addAndGet(DAY);
        assertTrue(run(p, "rewards claim").contains("Day 1"), "the cycle starts again");
        assertEquals(8, data(p).streak());
    }

    @Test
    void rollingMode() throws Exception {
        var rewardsFile = core.configs().load(plugin, "rewards.yml");
        rewardsFile.set("daily.reset", "rolling");
        rewardsFile.save();
        plugin.reload();
        PlayerMock p = join("Alice");
        run(p, "rewards claim");
        now.addAndGet(DAY - 60_000);
        assertTrue(run(p, "rewards claim").contains("already claimed"));
        now.addAndGet(60_000);
        assertTrue(run(p, "rewards claim").contains("Day 2"));
        now.addAndGet(2 * DAY + 1);
        assertTrue(run(p, "rewards claim").contains("Day 1"));
    }

    @Test
    void playtimeRewards() throws Exception {
        PlayerMock p = join("Alice");
        RewardConfig.Entry hour = plugin.rewardConfig().playtimeEntry("first-hour");
        RewardConfig.Entry repeat = plugin.rewardConfig().playtimeEntry("every-two-hours");
        playtimeSeconds.set(30 * 60);
        assertEquals(RewardResult.NOT_READY, plugin.rewards().claimPlaytime(p, hour));
        assertEquals(30, plugin.rewards().playtimeMissing(p, data(p), hour));
        playtimeSeconds.set(250 * 60);
        assertEquals(RewardResult.CLAIMED, plugin.rewards().claimPlaytime(p, hour));
        assertEquals(RewardResult.ALREADY_CLAIMED, plugin.rewards().claimPlaytime(p, hour));
        assertEquals(2, plugin.rewards().playtimeAvailable(p, data(p), repeat));
        assertEquals(RewardResult.CLAIMED, plugin.rewards().claimPlaytime(p, repeat));
        assertEquals(RewardResult.CLAIMED, plugin.rewards().claimPlaytime(p, repeat));
        assertEquals(RewardResult.NOT_READY, plugin.rewards().claimPlaytime(p, repeat));
        assertEquals(250.0 + 400.0, economy.balances.get(p.getUniqueId()), 0.001);
        assertEquals(110, plugin.rewards().playtimeMissing(p, data(p), repeat));
    }

    @Test
    void rankRewards() throws Exception {
        PlayerMock p = join("Alice");
        RewardConfig.Entry vip = plugin.rewardConfig().rankEntry("vip");
        assertEquals(RewardResult.NO_PERMISSION, plugin.rewards().claimRank(p, vip));
        p.addAttachment(plugin, "nexusrewards.rank.vip", true);
        assertEquals(RewardResult.CLAIMED, plugin.rewards().claimRank(p, vip));
        assertEquals(2, count(p, Material.GOLDEN_APPLE));
        assertEquals(RewardResult.NOT_READY, plugin.rewards().claimRank(p, vip));
        now.addAndGet(DAY);
        assertEquals(RewardResult.CLAIMED, plugin.rewards().claimRank(p, vip));
    }

    @Test
    void menusClaimDailyPlaytimeAndRank() throws Exception {
        PlayerMock p = join("Alice");
        playtimeSeconds.set(61 * 60);
        run(p, "rewards menu");
        assertInstanceOf(RewardsMenu.class, holder(p));
        click(p, "Day 1");
        assertEquals(16, count(p, Material.BREAD));
        assertTrue(name(top(p).getItem(10)).contains("Claimed today"), name(top(p).getItem(10)));
        click(p, "Day 2"); // upcoming: nothing happens
        assertEquals(0, count(p, Material.IRON_INGOT));
        click(p, "Playtime rewards");
        assertInstanceOf(RewardListMenu.class, holder(p));
        click(p, "First hour");
        assertEquals(16, count(p, Material.IRON_INGOT));
        click(p, "Ten hours");
        assertTrue(drain(p).contains("isn't ready"));
        click(p, "Back");
        click(p, "Rank rewards");
        click(p, "VIP daily");
        assertTrue(drain(p).contains("don't have access"));
    }

    @Test
    void fullInventoryRefuses() throws Exception {
        PlayerMock p = join("Alice");
        for (int i = 0; i < 36; i++) {
            p.getInventory().setItem(i, ItemStack.of(Material.DIRT, 64));
        }
        assertTrue(run(p, "rewards claim").contains("Make room"));
        assertEquals(0, data(p).streak());
        assertTrue(plugin.rewards().dailyReady(data(p)));
    }

    @Test
    void persistenceAdminAndNotifications() throws Exception {
        PlayerMock p = server.addPlayer("Alice");
        settle();
        server.getScheduler().performTicks(80);
        assertTrue(drain(p).contains("reward(s) to claim"), "join notification");
        run(p, "rewards claim");
        playtimeSeconds.set(3600);
        plugin.rewards().claimPlaytime(p, plugin.rewardConfig().playtimeEntry("first-hour"));
        settle();
        PlayerRewards stored = new RewardRepository(core.database()).load(p.getUniqueId()).get(5, TimeUnit.SECONDS);
        assertEquals(1, stored.streak());
        assertEquals(1, stored.claim("playtime:first-hour").times());

        ConsoleCommandSenderMock console = server.getConsoleSender();
        server.dispatchCommand(console, "rewards streak Alice");
        assertTrue(TextFormatter.plain(console.nextComponentMessage()).contains("streak 1"));
        server.dispatchCommand(console, "rewards reset Alice");
        settle();
        assertTrue(TextFormatter.plain(console.nextComponentMessage()).contains("Reset"));
        assertEquals(0, data(p).streak());
        stored = new RewardRepository(core.database()).load(p.getUniqueId()).get(5, TimeUnit.SECONDS);
        assertEquals(0, stored.streak());
        assertTrue(run(p, "rewards reset Alice").contains("permission"));
        server.dispatchCommand(console, "rewards claim");
        assertTrue(TextFormatter.plain(console.nextComponentMessage()).contains("player"));
    }

    private void setting(String path, Object value) {
        plugin.settingsFile().set(path, value);
        plugin.settingsFile().save();
        plugin.reload();
    }

    @Test
    void weeklyAndMonthlyRewardsOncePerPeriod() throws Exception {
        PlayerMock p = join("Alice"); // 2026-01-10 is a Saturday
        RewardConfig.Entry weekly = plugin.rewardConfig().entry(RewardKind.WEEKLY, "weekly-supplies");
        RewardConfig.Entry vip = plugin.rewardConfig().entry(RewardKind.WEEKLY, "vip-weekly");
        RewardConfig.Entry monthly = plugin.rewardConfig().entry(RewardKind.MONTHLY, "monthly-chest");
        int before = plugin.rewards().claimableCount(p);
        assertEquals(RewardResult.CLAIMED, plugin.rewards().claimPeriodic(p, RewardKind.WEEKLY, weekly));
        assertEquals(32, count(p, Material.COOKED_BEEF));
        assertEquals(RewardResult.ALREADY_CLAIMED, plugin.rewards().claimPeriodic(p, RewardKind.WEEKLY, weekly));
        assertEquals(RewardResult.NO_PERMISSION, plugin.rewards().claimPeriodic(p, RewardKind.WEEKLY, vip));
        assertEquals(RewardResult.CLAIMED, plugin.rewards().claimPeriodic(p, RewardKind.MONTHLY, monthly));
        assertEquals(before - 2, plugin.rewards().claimableCount(p));
        // Sunday is still the same week (weeks start on Monday) ...
        now.addAndGet(DAY);
        assertEquals(RewardResult.ALREADY_CLAIMED, plugin.rewards().claimPeriodic(p, RewardKind.WEEKLY, weekly));
        assertEquals(12 * 3_600_000L, plugin.rewards().untilNextPeriod(RewardKind.WEEKLY));
        // ... Monday starts a new one.
        now.addAndGet(DAY);
        assertEquals(RewardResult.CLAIMED, plugin.rewards().claimPeriodic(p, RewardKind.WEEKLY, weekly));
        assertEquals(RewardResult.ALREADY_CLAIMED, plugin.rewards().claimPeriodic(p, RewardKind.MONTHLY, monthly));
        now.addAndGet(22 * DAY); // February
        assertEquals(RewardResult.CLAIMED, plugin.rewards().claimPeriodic(p, RewardKind.MONTHLY, monthly));
        assertEquals(5000.0 * 2 + 750 * 2, economy.balances.get(p.getUniqueId()), 0.001);

        // Menu: weekly button, claim by clicking.
        now.addAndGet(7 * DAY);
        run(p, "rewards menu");
        click(p, "Weekly rewards");
        assertInstanceOf(RewardListMenu.class, holder(p));
        click(p, "Weekly supplies");
        assertEquals(32 * 3, count(p, Material.COOKED_BEEF));
        assertTrue(drain(p).contains("You claimed"));
        click(p, "Weekly supplies");
        assertTrue(drain(p).contains("already claimed"));

        // Stored: a restart keeps the claim.
        settle();
        PlayerRewards stored = new RewardRepository(core.database()).load(p.getUniqueId()).get(5, TimeUnit.SECONDS);
        assertEquals(3, stored.claim("weekly:weekly-supplies").times());
    }

    @Test
    void streakBonusAddsMoney() throws Exception {
        PlayerMock p = join("Alice");
        p.setOp(true);
        run(p, "rewards setstreak Alice 3");
        double dayMoney = plugin.rewardConfig().days().get(3).rewards().money();
        String out = run(p, "rewards claim"); // streak 4: +15 %
        assertTrue(out.contains("Streak bonus: +15%"), out);
        assertEquals(250.0, dayMoney, 0.001);
        assertEquals(dayMoney * 1.15, economy.balances.get(p.getUniqueId()), 0.001);
        assertEquals(50.0, plugin.rewardConfig().streakBonus(40), 0.001, "capped at max-percent");
        assertEquals(0.0, plugin.rewardConfig().streakBonus(1), 0.001);
    }

    @Test
    void historyListsClaims() throws Exception {
        PlayerMock p = join("Alice");
        run(p, "rewards claim");
        now.addAndGet(60_000);
        plugin.rewards().claimPeriodic(p, RewardKind.WEEKLY, plugin.rewardConfig().entry(RewardKind.WEEKLY, "weekly-supplies"));
        settle();
        var list = plugin.rewards().history(p.getUniqueId());
        settle();
        var rows = list.get(5, TimeUnit.SECONDS);
        assertEquals(2, rows.size());
        assertEquals("weekly:weekly-supplies", rows.get(0).reward(), "newest first");
        assertEquals("daily:1", rows.get(1).reward());

        run(p, "rewards history");
        assertInstanceOf(HistoryMenu.class, holder(p));
        settle();
        assertTrue(((HistoryMenu) holder(p)).loaded());
        click(p, "Weekly supplies");
        click(p, "Day 1");
        // Other players' history needs the admin permission.
        PlayerMock bob = join("Bob");
        assertTrue(run(bob, "rewards history Alice").contains("permission"));
        bob.setOp(true);
        run(bob, "rewards history Alice");
        settle();
        assertInstanceOf(HistoryMenu.class, holder(bob));
        assertTrue(name(top(bob).getItem(4)).contains("Claim history"));
        // Reset clears the history too.
        server.dispatchCommand(server.getConsoleSender(), "rewards reset Alice");
        settle();
        var after = plugin.rewards().history(p.getUniqueId());
        settle();
        assertEquals(0, after.get(5, TimeUnit.SECONDS).size());
    }

    @Test
    void afkTimeDoesNotCountForPlaytimeRewards() throws Exception {
        plugin.rewards().setTotalPlaytime(p -> 600);
        plugin.rewards().resetPlaytime();
        PlayerMock p = join("Alice");
        assertEquals(600, data(p).activeSeconds(), "starts from the total playtime");
        plugin.rewards().countActive(60, false);
        assertEquals(660, data(p).activeSeconds());
        now.addAndGet(6 * 60_000L); // idle for 6 minutes (afk-after-minutes: 5)
        assertFalse(plugin.rewards().isActive(p));
        plugin.rewards().countActive(60, false);
        assertEquals(660, data(p).activeSeconds(), "AFK minute not counted");
        p.simulatePlayerMove(p.getLocation().add(2, 0, 0));
        assertTrue(plugin.rewards().isActive(p));
        plugin.rewards().countActive(60, true);
        assertEquals(720, data(p).activeSeconds());
        assertEquals(12, plugin.rewards().playtimeMinutes(p));
        settle();
        PlayerRewards stored = new RewardRepository(core.database()).load(p.getUniqueId()).get(5, TimeUnit.SECONDS);
        assertEquals(720, stored.activeSeconds());

        // count-afk-playtime: true uses all online time.
        setting("anti-exploit.count-afk-playtime", true);
        assertEquals(10, plugin.rewards().playtimeMinutes(p));
        setting("anti-exploit.count-afk-playtime", false);

        // Saved on quit and read back on the next join.
        plugin.rewards().countActive(60, false);
        p.disconnect();
        settle();
        stored = new RewardRepository(core.database()).load(p.getUniqueId()).get(5, TimeUnit.SECONDS);
        assertEquals(780, stored.activeSeconds());
    }

    @Test
    void dailyLimitPerIpAddress() throws Exception {
        setting("anti-exploit.max-daily-claims-per-ip", 1);
        PlayerMock a = joinFrom("Alice", "203.0.113.7");
        PlayerMock b = joinFrom("Bob", "203.0.113.7");
        assertEquals(a.getAddress().getAddress().getHostAddress(), b.getAddress().getAddress().getHostAddress(),
                "(setup) same address");
        assertTrue(run(a, "rewards claim").contains("You claimed"));
        assertTrue(run(b, "rewards claim").contains("already claimed from your connection"));
        b.addAttachment(plugin, "nexusrewards.bypass.ip-limit", true);
        assertTrue(run(b, "rewards claim").contains("You claimed"));
        // The count is stored (hashed), so it holds after a rejoin, and a new day resets it.
        PlayerMock c = joinFrom("Carol", "203.0.113.7");
        PlayerMock other = joinFrom("Dave", "198.51.100.4");
        assertTrue(run(other, "rewards claim").contains("You claimed"), "another address isn't limited");
        assertTrue(run(c, "rewards claim").contains("already claimed from your connection"));
        try (var conn = core.database().getConnection(); var st = conn.createStatement();
             var rs = st.executeQuery("SELECT ip_hash FROM " + core.database().table("reward_ip_claims"))) {
            assertTrue(rs.next());
            assertFalse(rs.getString(1).contains("203.0.113"));
            assertEquals(64, rs.getString(1).length());
        }
        now.addAndGet(DAY);
        assertTrue(run(c, "rewards claim").contains("still loading"), "today's count is read first");
        assertTrue(run(c, "rewards claim").contains("You claimed"));
    }

    @Test
    void newPlayersWaitBeforeClaiming() throws Exception {
        setting("anti-exploit.min-playtime-minutes", 30);
        plugin.rewards().setTotalPlaytime(p -> 10 * 60);
        PlayerMock p = join("Alice");
        assertTrue(run(p, "rewards claim").contains("Play 20 more minute(s)"));
        assertEquals(RewardResult.TOO_NEW, plugin.rewards().claimPeriodic(p, RewardKind.WEEKLY,
                plugin.rewardConfig().entry(RewardKind.WEEKLY, "weekly-supplies")));
        plugin.rewards().setTotalPlaytime(pl -> 30 * 60);
        assertTrue(run(p, "rewards claim").contains("You claimed"));
    }
}
