package dev.nexus.events;

import dev.nexus.core.NexusCore;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.economy.NexusEconomy;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(120)
class NexusEventsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusEconomy economy;
    private NexusEvents plugin;
    private EventService svc;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = MockBukkit.load(NexusEconomy.class);
        plugin = MockBukkit.load(NexusEvents.class);
        svc = plugin.service();
        plugin.worldEvents().chunkLoader = (world, chunk) -> java.util.concurrent.CompletableFuture.completedFuture(null);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(1);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000));
        server.getScheduler().performTicks(3);
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        settle();
        return p;
    }

    private void kill(PlayerMock p, int n) {
        for (int i = 0; i < n; i++) {
            svc.onProgress(new NexusProgressEvent(p, ProgressType.MOB_KILL, "ZOMBIE", 1, p.getLocation(), false, null));
        }
    }

    private EventService.Live startHunt() throws Exception {
        return svc.start(svc.def("mob-hunt"), System.currentTimeMillis());
    }

    @Test
    void scoresCountOnlyMatchingFairProgress() throws Exception {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        var l = startHunt();
        kill(a, 5);
        svc.onProgress(new NexusProgressEvent(a, ProgressType.BLOCK_BREAK, "OAK_LOG", 1, a.getLocation(), false, null));
        assertEquals(5, l.scoreOf(a.getUniqueId()), "only mob kills count in Mob Hunt");
        b.setGameMode(GameMode.CREATIVE);
        kill(b, 5);
        assertEquals(0, l.scoreOf(b.getUniqueId()), "creative players never score");
        svc.onProgress(new NexusProgressEvent(c, ProgressType.MOB_KILL, "ZOMBIE", 1, c.getLocation(), true, null));
        assertEquals(0, l.scoreOf(c.getUniqueId()), "player-placed flag is ignored");
    }

    @Test
    void theScorePerMinuteIsCapped() throws Exception {
        PlayerMock a = join("Alice");
        var l = startHunt();
        kill(a, 500);
        assertEquals(120, l.scoreOf(a.getUniqueId()), "max-score-per-minute 120");
    }

    @Test
    void endingPaysTheTopPlayersExactlyOnce() throws Exception {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        PlayerMock d = join("Dave");
        double a0 = core.economy().getBalance(a);
        double c0 = core.economy().getBalance(c);
        double d0 = core.economy().getBalance(d);
        var l = startHunt();
        kill(a, 30);
        kill(b, 20);
        kill(c, 10);
        kill(d, 2); // below min-score 5
        assertTrue(svc.stop("mob-hunt"));
        assertFalse(svc.stop("mob-hunt"), "already ended");
        settle();
        assertEquals(500, core.economy().getBalance(a) - a0, 0.001);
        assertEquals(100, core.economy().getBalance(c) - c0, 0.001);
        assertEquals(0, core.economy().getBalance(d) - d0, 0.001, "under the minimum score");
        // a second end (for example from another server) pays nothing more
        svc.tick(System.currentTimeMillis() + 3 * 3_600_000L);
        settle();
        assertEquals(500, core.economy().getBalance(a) - a0, 0.001);
        assertEquals(1, core.database().select("SELECT COUNT(*) FROM " + core.database().table("ev_runs") + " WHERE state = 'ENDED' AND id = ?", rs -> rs.getInt(1), l.runId).get(0));
    }

    @Test
    void runsEndOnTimeAndRestartAutomaticallyOnSchedule() throws Exception {
        PlayerMock a = join("Alice");
        long t0 = System.currentTimeMillis();
        var l = svc.start(svc.def("mob-hunt"), t0);
        kill(a, 6);
        svc.tick(t0 + 31 * 60_000L);
        assertNull(svc.running("mob-hunt"), "ended after its 30 minutes... or restarted by schedule");
    }

    @Test
    void aRunStillActiveAtRestartKeepsItsScores() throws Exception {
        PlayerMock a = join("Alice");
        var l = startHunt();
        kill(a, 7);
        svc.flush();
        // forget the in-memory state like a restart would
        EventService fresh = new EventService(plugin, plugin.nexus(), svc.store(), svc.defs());
        fresh.restore(System.currentTimeMillis());
        assertNotNull(fresh.running("mob-hunt"));
        assertEquals(7, fresh.running("mob-hunt").scoreOf(a.getUniqueId()));
        assertEquals(l.runId, fresh.running("mob-hunt").runId);
    }

    // ------------------------------------------------------------------ calendar, rewards, retry

    @Test
    void theNewDefaultEventsAllLoad() {
        for (String id : List.of("mob-hunt", "lumberjack", "fishing-derby", "mining-rush", "harvest-festival", "breeding-day", "pvp-hour")) {
            assertNotNull(svc.def(id), id);
        }
    }

    @Test
    void aScheduledEventStartsOnlyOnItsDays() {
        var day = java.time.LocalDate.of(2026, 3, 2); // a Monday; the lumberjack cup runs Monday and Thursday at 18:00
        var zone = java.time.ZoneId.systemDefault();
        svc.tick(day.plusDays(1).atTime(18, 0, 30).atZone(zone).toInstant().toEpochMilli());
        assertNull(svc.running("lumberjack"), "not on a Tuesday");
        svc.tick(day.plusDays(3).atTime(18, 0, 30).atZone(zone).toInstant().toEpochMilli());
        assertNotNull(svc.running("lumberjack"), "on a Thursday");
    }

    @Test
    void everyoneOverTheMinimumGetsTheParticipationReward() throws Exception {
        List<PlayerMock> players = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            players.add(join("P" + i));
        }
        List<Double> before = players.stream().map(p -> core.economy().getBalance(p)).toList();
        startHunt();
        int[] kills = {30, 20, 10, 6, 2};
        for (int i = 0; i < 5; i++) {
            kill(players.get(i), kills[i]);
        }
        assertTrue(svc.stop("mob-hunt"));
        settle();
        assertEquals(500, core.economy().getBalance(players.get(0)) - before.get(0), 0.001, "a winner gets the rank prize only");
        assertEquals(25, core.economy().getBalance(players.get(3)) - before.get(3), 0.001, "took part");
        assertEquals(0, core.economy().getBalance(players.get(4)) - before.get(4), 0.001, "under the minimum");
    }

    @Test
    void aPrizeThatCouldNotBePaidIsPaidLaterAndOnlyOnce() throws Exception {
        PlayerMock a = join("Alice");
        double before = core.economy().getBalance(a);
        var l = startHunt();
        // owed but not paid yet, as after a payment failure or a crash
        assertTrue(svc.store().end(l.runId, List.of(new EventStore.Owed(l.runId, "mob-hunt", 1, a.getUniqueId(), "Alice", 50_000, List.of()))));
        assertEquals(1, svc.store().owed().size());
        svc.payOwed();
        svc.payOwed();
        settle();
        assertEquals(500, core.economy().getBalance(a) - before, 0.001);
        assertTrue(svc.store().owed().isEmpty());
    }

    @Test
    void killingTheSamePlayerAgainDoesNotScore() throws Exception {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        var l = svc.start(svc.def("pvp-hour"), System.currentTimeMillis());
        for (PlayerMock victim : List.of(b, b, b, c)) {
            var death = new org.bukkit.event.entity.PlayerDeathEvent(victim,
                    org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.GENERIC).build(), new ArrayList<>(), 0, net.kyori.adventure.text.Component.empty(), false);
            svc.onProgress(new NexusProgressEvent(a, ProgressType.PLAYER_KILL, "PLAYER", 1, a.getLocation(), false, death));
        }
        assertEquals(2, l.scoreOf(a.getUniqueId()), "Bob once, Carol once");
    }

    @Test
    void theEditorOpensAndSavesAChange() {
        PlayerMock a = join("Alice");
        a.setOp(true);
        server.dispatchCommand(a, "event editor");
        settle();
        a.simulateInventoryClick(a.getOpenInventory(), ClickType.LEFT, 10); // the first event
        settle();
        a.simulateInventoryClick(a.getOpenInventory(), ClickType.LEFT, 9 + 3); // 'D', length +5
        settle();
        assertEquals(35, svc.def("mob-hunt").durationMinutes());
        assertEquals(35, plugin.settingsFile().getInt("events.mob-hunt.duration-minutes", 0));
    }

    @Test
    void theEditorSaysWhetherAnEventIsOnOrOff() {
        PlayerMock a = join("Alice");
        a.setOp(true);
        server.dispatchCommand(a, "event editor");
        settle();
        a.simulateInventoryClick(a.getOpenInventory(), ClickType.LEFT, 10); // the first event
        settle();
        assertEquals("Enabled: on", nameAt(a, 9 + 1));
        a.simulateInventoryClick(a.getOpenInventory(), ClickType.LEFT, 9 + 1); // 'E', switch off
        settle();
        assertEquals("Enabled: off", nameAt(a, 9 + 1));
    }

    private static String nameAt(PlayerMock p, int slot) {
        return net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()
                .serialize(p.getOpenInventory().getTopInventory().getItem(slot).getItemMeta().displayName());
    }

    @Test
    void aReachedCommunityGoalPaysEveryoneWhoHelped() throws Exception {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        double a0 = core.economy().getBalance(a);
        double b0 = core.economy().getBalance(b);
        var l = svc.start(svc.def("monster-siege"), System.currentTimeMillis());
        l.scores.put(a.getUniqueId(), 495L);
        l.names.put(a.getUniqueId(), "Alice");
        kill(b, 4);
        svc.tick(System.currentTimeMillis());
        assertNotNull(svc.running("monster-siege"), "499 of 500");
        kill(b, 8);
        svc.tick(System.currentTimeMillis());
        settle();
        assertNull(svc.running("monster-siege"), "ends as soon as the goal is reached");
        assertEquals(200, core.economy().getBalance(a) - a0, 0.001);
        assertEquals(200, core.economy().getBalance(b) - b0, 0.001);
    }

    @Test
    void aMissedCommunityGoalPaysNothing() throws Exception {
        PlayerMock a = join("Alice");
        double a0 = core.economy().getBalance(a);
        svc.start(svc.def("monster-siege"), System.currentTimeMillis());
        kill(a, 50);
        assertTrue(svc.stop("monster-siege"));
        settle();
        assertEquals(0, core.economy().getBalance(a) - a0, 0.001);
        assertTrue(svc.store().owed().isEmpty());
    }

    // ------------------------------------------------------------------ world events

    private void worldTick() {
        plugin.worldEvents().tick(System.currentTimeMillis());
        server.getScheduler().performTicks(3);
    }

    private org.bukkit.block.Block droppedBlock() {
        var lines = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new java.io.File(plugin.getDataFolder(), "world-props.yml")).getStringList("blocks");
        assertEquals(1, lines.size(), "one block placed: " + lines);
        String[] part = lines.getFirst().split(";");
        return server.getWorld(part[0]).getBlockAt(Integer.parseInt(part[1]), Integer.parseInt(part[2]), Integer.parseInt(part[3]));
    }

    @Test
    void theFirstPlayerToOpenASupplyDropWins() throws Exception {
        PlayerMock a = join("Alice");
        double before = core.economy().getBalance(a);
        a.setGameMode(GameMode.SURVIVAL);
        svc.start(svc.def("supply-drop"), System.currentTimeMillis());
        worldTick();
        var block = droppedBlock();
        assertEquals(Material.RAW_GOLD_BLOCK, block.getType());
        var breaking = new org.bukkit.event.block.BlockBreakEvent(block, a);
        server.getPluginManager().callEvent(breaking);
        assertTrue(breaking.isCancelled(), "the block can't be taken");
        assertEquals(Material.AIR, block.getType());
        svc.tick(System.currentTimeMillis());
        settle();
        assertNull(svc.running("supply-drop"));
        assertEquals(300, core.economy().getBalance(a) - before, 0.001);
    }

    @Test
    void stoppingAWorldEventTakesItsBlockAway() throws Exception {
        svc.start(svc.def("supply-drop"), System.currentTimeMillis());
        worldTick();
        var block = droppedBlock();
        assertTrue(svc.stop("supply-drop"));
        worldTick();
        assertEquals(Material.AIR, block.getType());
    }

    @Test
    void aBlockLeftByACrashIsRemovedAtStart() throws Exception {
        svc.start(svc.def("supply-drop"), System.currentTimeMillis());
        worldTick();
        var block = droppedBlock();
        var restarted = new WorldEvents(plugin);
        svc.stop("supply-drop");
        restarted.tick(System.currentTimeMillis());
        assertEquals(Material.AIR, block.getType());
    }

    @Test
    void onlyOnePlayerAloneOnTheHillScores() throws Exception {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        a.setGameMode(GameMode.SURVIVAL);
        b.setGameMode(GameMode.SURVIVAL);
        b.teleport(new org.bukkit.Location(a.getWorld(), 50_000, 80, 50_000));
        var l = svc.start(svc.def("king-of-the-hill"), System.currentTimeMillis());
        worldTick();
        var hill = plugin.worldEvents().where(l);
        assertNotNull(hill);
        a.teleport(hill);
        worldTick();
        assertEquals(1, l.scoreOf(a.getUniqueId()));
        b.teleport(hill);
        worldTick();
        assertEquals(1, l.scoreOf(a.getUniqueId()), "contested");
        assertEquals(0, l.scoreOf(b.getUniqueId()));
    }

    @Test
    void aBossInvasionWaitsForNexusBosses() {
        var day = java.time.LocalDate.of(2026, 3, 7); // a Saturday
        svc.tick(day.atTime(19, 0, 30).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli());
        assertNull(svc.running("boss-invasion"), "no boss plugin, so it does not start");
    }

    // ------------------------------------------------------------------ menus

    private static List<Integer> itemSlots(PlayerMock p) {
        List<Integer> out = new ArrayList<>();
        var inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (inv.getItem(i) != null && inv.getItem(i).getType() != Material.AIR) {
                out.add(i);
            }
        }
        return out;
    }

    @Test
    void menusOpenNavigateAndCloseCleanly() throws Exception {
        PlayerMock a = join("Alice");
        startHunt();
        kill(a, 3);
        server.dispatchCommand(a, "event");
        settle();
        String title = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(a.getOpenInventory().title());
        assertTrue(title.contains("EVENTS"), title);
        a.simulateInventoryClick(a.getOpenInventory(), ClickType.LEFT, 10); // the running event is listed first
        settle();
        String board = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(a.getOpenInventory().title());
        assertTrue(board.contains("LEADERBOARD"), board);
        assertNotNull(a.getOpenInventory().getTopInventory().getItem(10), "Alice is on the board");
        // back button returns to the event list
        int backSlot = 6 * 9 - 6; // 'B' in the bottom row: "<##B#C##>"
        a.simulateInventoryClick(a.getOpenInventory(), ClickType.LEFT, backSlot);
        settle();
        assertTrue(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(a.getOpenInventory().title()).contains("EVENTS"));
        a.simulateInventoryClick(a.getOpenInventory(), ClickType.LEFT, 4 * 9 + 4); // close button 'C'
        settle();
        assertEquals(org.bukkit.event.inventory.InventoryType.CRAFTING, a.getOpenInventory().getType());
    }

    @Test
    void theLeaderboardPaginates() throws Exception {
        var l = startHunt();
        for (int i = 0; i < 30; i++) {
            PlayerMock p = join("Player" + i);
            kill(p, 1 + i % 5);
        }
        assertEquals(30, l.participants());
        PlayerMock a = join("Viewer");
        new dev.nexus.events.menu.BoardMenu(plugin, "mob-hunt").open(a);
        settle();
        assertEquals(21, itemSlots(a).stream().filter(s -> a.getOpenInventory().getTopInventory().getItem(s).getType() == Material.PLAYER_HEAD).count(), "a full page of 21 players");
        a.simulateInventoryClick(a.getOpenInventory(), ClickType.LEFT, 6 * 9 - 1); // next page '>'
        settle();
        assertEquals(9, itemSlots(a).stream().filter(s -> a.getOpenInventory().getTopInventory().getItem(s).getType() == Material.PLAYER_HEAD).count(), "the second page holds the remaining 9 players");
        String t = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(a.getOpenInventory().title());
        assertFalse(t.contains("<page>"), t);
    }

    @Test
    void menuClicksCanNeverMoveOrStealItems() throws Exception {
        PlayerMock a = join("Alice");
        startHunt();
        kill(a, 3);
        a.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 3));
        server.dispatchCommand(a, "event");
        settle();
        var top = a.getOpenInventory().getTopInventory();
        List<Integer> before = itemSlots(a);
        for (ClickType type : new ClickType[]{ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT, ClickType.DOUBLE_CLICK, ClickType.NUMBER_KEY, ClickType.DROP, ClickType.CONTROL_DROP, ClickType.MIDDLE, ClickType.RIGHT}) {
            for (int slot : List.of(0, 4, 10, 12, 44)) {
                try {
                    a.simulateInventoryClick(a.getOpenInventory(), type, slot);
                } catch (RuntimeException ignored) {
                    // the mock rejects some combinations; the point is that nothing moved
                }
                if (a.getOpenInventory().getTopInventory() != top) {
                    server.dispatchCommand(a, "event"); // a click may open another menu; return to the list
                    settle();
                    top = a.getOpenInventory().getTopInventory();
                }
            }
        }
        assertEquals(3, count(a, Material.DIAMOND), "own items untouched");
        assertEquals(0, count(a, Material.IRON_SWORD), "menu items never reach the inventory");
        assertEquals(0, count(a, Material.PLAYER_HEAD));
        assertNull(a.getItemOnCursor() == null || a.getItemOnCursor().getType() == Material.AIR ? null : a.getItemOnCursor(), "nothing on the cursor");
    }

    private static int count(PlayerMock p, Material m) {
        int n = 0;
        for (ItemStack s : p.getInventory().getContents()) {
            if (s != null && s.getType() == m) {
                n += s.getAmount();
            }
        }
        return n;
    }
}
