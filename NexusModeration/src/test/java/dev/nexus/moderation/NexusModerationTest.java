package dev.nexus.moderation;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.moderation.menu.HistoryMenu;
import dev.nexus.moderation.menu.ReportsMenu;
import dev.nexus.network.NetworkService;
import dev.nexus.network.NetworkSettings;
import dev.nexus.network.NetworkStore;
import net.kyori.adventure.text.Component;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.net.InetAddress;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class NexusModerationTest {

    private ServerMock server;
    private NexusCore core;
    private NexusModeration plugin;
    private ModerationService service;
    private PlayerMock staff;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusModeration.class);
        service = plugin.service();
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

    private void settleAll() {
        for (int i = 0; i < 4; i++) {
            settle();
        }
    }

    private <T> T result(CompletableFuture<T> f) {
        for (int i = 0; i < 8 && !f.isDone(); i++) {
            settle();
        }
        assertTrue(f.isDone());
        return f.join();
    }

    /** Chat runs on its own thread in the mock; give it time. */
    private void chatSettle() {
        try {
            Thread.sleep(400);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        settleAll();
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

    private String run(PlayerMock who, String command) {
        server.dispatchCommand(who, command);
        settleAll();
        return drain(who);
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null ? ""
                : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private static int slotNamed(PlayerMock p, String text) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    private AsyncPlayerPreLoginEvent preLogin(String name, UUID id) throws Exception {
        AsyncPlayerPreLoginEvent e = new AsyncPlayerPreLoginEvent(name, InetAddress.getLoopbackAddress(), id);
        Thread t = new Thread(() -> server.getPluginManager().callEvent(e), "login-test");
        t.start();
        t.join(10_000);
        return e;
    }

    // ------------------------------------------------------------------ durations

    @Test
    void durationsParseAndFormat() {
        assertEquals(1_800_000L, Durations.parse("30m").getAsLong());
        assertEquals(86_400_000L + 2 * 3_600_000L, Durations.parse("1d2h").getAsLong());
        assertEquals(7 * 86_400_000L, Durations.parse("1w").getAsLong());
        assertEquals(0L, Durations.parse("perm").getAsLong());
        assertTrue(Durations.parse("abc").isEmpty());
        assertTrue(Durations.parse("10").isEmpty());
        assertTrue(Durations.parse("0m").isEmpty());
        assertTrue(Durations.parse("").isEmpty());
        assertTrue(Durations.parse("99999999d").isEmpty(), "absurd lengths are refused");
        assertEquals("1d 2h", Durations.format(86_400_000L + 2 * 3_600_000L));
        assertEquals("permanent", Durations.format(0));
    }

    // ------------------------------------------------------------------ bans

    @Test
    void banKicksAndKeepsThemOut() throws Exception {
        PlayerMock bad = join("Badguy");
        String out = run(staff, "mod ban Badguy griefing the spawn");
        assertTrue(out.contains("saved"), out);
        assertFalse(bad.isOnline(), "kicked");
        AsyncPlayerPreLoginEvent e = preLogin("Badguy", bad.getUniqueId());
        assertEquals("KICK_BANNED", e.getResult().name());
        assertTrue(TextFormatter.plain(e.kickMessage()).contains("griefing the spawn"));
        // someone else can still log in
        assertEquals("ALLOWED", preLogin("Other", UUID.randomUUID()).getResult().name());
    }

    @Test
    void shortCommandsWorkToo() throws Exception {
        PlayerMock bad = join("Badguy");
        run(staff, "ban Badguy short form");
        assertFalse(bad.isOnline());
        assertEquals("KICK_BANNED", preLogin("Badguy", bad.getUniqueId()).getResult().name());
        run(staff, "unban Badguy");
        assertEquals("ALLOWED", preLogin("Badguy", bad.getUniqueId()).getResult().name());
    }

    @Test
    void unbanLiftsAndIsLoggedAsLifted() throws Exception {
        PlayerMock bad = join("Badguy");
        run(staff, "mod tempban Badguy 2h testing");
        String out = run(staff, "mod unban Badguy");
        assertTrue(out.contains("was lifted"), out);
        assertEquals("ALLOWED", preLogin("Badguy", bad.getUniqueId()).getResult().name());
        List<Punishment> rows = result(service.store().history(bad.getUniqueId(), 10));
        assertEquals(1, rows.size());
        assertEquals("Staffer", rows.get(0).liftedBy());
        assertEquals("Nothing", run(staff, "mod unban Badguy").contains("nothing to lift") ? "Nothing" : "other");
    }

    @Test
    void expiredBansNoLongerBlock() throws Exception {
        UUID id = UUID.randomUUID();
        long now = System.currentTimeMillis();
        result(service.store().insert(new Punishment(0, PunishmentType.BAN, id, "Old", ModerationService.CONSOLE, "Console", "old", now - 7200_000, now - 3600_000, 0, "")));
        assertEquals("ALLOWED", preLogin("Old", id).getResult().name());
        result(service.store().insert(new Punishment(0, PunishmentType.BAN, id, "Old", ModerationService.CONSOLE, "Console", "now", now, now + 3600_000, 0, "")));
        assertEquals("KICK_BANNED", preLogin("Old", id).getResult().name());
    }

    @Test
    void badLengthIsRefusedAndNothingIsStored() {
        PlayerMock bad = join("Badguy");
        String out = run(staff, "mod tempban Badguy soon spam");
        assertTrue(out.contains("is not a length"), out);
        assertTrue(bad.isOnline());
        assertTrue(result(service.store().history(bad.getUniqueId(), 5)).isEmpty());
    }

    @Test
    void exemptPlayersAndYourselfCannotBePunished() {
        PlayerMock boss = join("Boss");
        boss.addAttachment(plugin, "nexusmoderation.exempt", true);
        assertTrue(run(staff, "mod ban Boss no").contains("cannot punish"));
        assertTrue(boss.isOnline());
        assertTrue(run(staff, "mod ban Staffer self").contains("cannot punish"));
    }

    @Test
    void playersWithoutPermissionAreRefused() {
        PlayerMock plain = join("Plain");
        PlayerMock other = join("Other");
        String out = run(plain, "mod ban Other x");
        assertTrue(out.toLowerCase().contains("permission"), out);
        assertTrue(other.isOnline());
    }

    @Test
    void offlinePlayersCanBeBannedByName() throws Exception {
        PlayerMock gone = join("Goner");
        UUID id = gone.getUniqueId();
        gone.disconnect();
        settleAll();
        String out = run(staff, "mod ban Goner left before the ban");
        assertTrue(out.contains("saved"), out);
        assertEquals("KICK_BANNED", preLogin("Goner", id).getResult().name());
    }

    @Test
    void unknownPlayerIsReported() {
        String out = run(staff, "mod ban Nobody123 x");
        assertTrue(out.toLowerCase().contains("nobody123"), out);
    }

    // ------------------------------------------------------------------ mutes

    @Test
    void mutedPlayersCannotChatOrUseBlockedCommands() {
        PlayerMock talker = join("Talker");
        PlayerMock listener = join("Listener");
        run(staff, "mod mute Talker spamming");
        drain(talker);
        List<String> heard = new java.util.concurrent.CopyOnWriteArrayList<>();
        server.getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
            public void chat(io.papermc.paper.event.player.AsyncChatEvent e) {
                if (!e.isCancelled()) {
                    heard.add(TextFormatter.plain(e.message()));
                }
            }
        }, plugin);
        talker.chat("hello everyone");
        chatSettle();
        assertFalse(heard.contains("hello everyone"), "nobody hears a muted player");
        String said = drain(talker);
        assertTrue(said.contains("You are muted"), said);
        var cmd = new org.bukkit.event.player.PlayerCommandPreprocessEvent(talker, "/msg Listener hi");
        server.getPluginManager().callEvent(cmd);
        assertTrue(cmd.isCancelled(), "blocked command");
        var ok = new org.bukkit.event.player.PlayerCommandPreprocessEvent(talker, "/spawn");
        server.getPluginManager().callEvent(ok);
        assertFalse(ok.isCancelled(), "other commands still work");
        assertTrue(drain(talker).contains("You are muted"));
        String un = run(staff, "mod unmute Talker");
        assertTrue(service.mute(talker.getUniqueId()).isEmpty(), "unmuted: [" + un + "]");
        listener.chat("sanity");
        chatSettle();
        assertTrue(heard.contains("sanity"), "the test can hear ordinary chat: " + heard);
        talker.chat("free again");
        chatSettle();
        assertTrue(heard.contains("free again"), "chat works again after the unmute: " + heard);
    }

    @Test
    void timedMuteEndsOnItsOwn() {
        PlayerMock talker = join("Talker");
        run(staff, "mod tempmute Talker 1m short one");
        assertTrue(service.mute(talker.getUniqueId()).isPresent());
        long past = System.currentTimeMillis() - 1000;
        service.cacheMute(talker.getUniqueId(), new Punishment(1, PunishmentType.MUTE, talker.getUniqueId(), "Talker", ModerationService.CONSOLE,
                "Console", "x", past - 60_000, past, 0, ""));
        assertTrue(service.mute(talker.getUniqueId()).isEmpty(), "expired mutes are ignored");
    }

    @Test
    void muteSurvivesRelogin() throws Exception {
        PlayerMock talker = join("Talker");
        UUID id = talker.getUniqueId();
        run(staff, "mod mute Talker for a while");
        talker.disconnect();
        settleAll();
        assertTrue(service.mute(id).isEmpty(), "cache is dropped on quit");
        preLogin("Talker", id);
        assertTrue(service.mute(id).isPresent(), "loaded again at login");
    }

    // ------------------------------------------------------------------ warnings

    @Test
    void warningsEscalateToAMuteAndThenABan() throws Exception {
        PlayerMock p = join("Rowdy");
        for (int i = 1; i <= 3; i++) {
            run(staff, "mod warn Rowdy warning " + i);
        }
        settleAll();
        assertTrue(service.mute(p.getUniqueId()).isPresent(), "third warning mutes");
        for (int i = 4; i <= 5; i++) {
            run(staff, "mod warn Rowdy warning " + i);
        }
        settleAll();
        settleAll();
        assertFalse(p.isOnline(), "fifth warning bans");
        assertEquals("KICK_BANNED", preLogin("Rowdy", p.getUniqueId()).getResult().name());
    }

    @Test
    void clearWarnsResetsTheCount() {
        PlayerMock p = join("Rowdy");
        run(staff, "mod warn Rowdy one");
        run(staff, "mod warn Rowdy two");
        assertTrue(run(staff, "mod clearwarns Rowdy").contains("Cleared 2"));
        run(staff, "mod warn Rowdy three");
        assertTrue(service.mute(p.getUniqueId()).isEmpty(), "back to one warning");
    }

    @Test
    void kickRemovesWithoutAPunishmentThatLasts() throws Exception {
        PlayerMock p = join("Rowdy");
        run(staff, "mod kick Rowdy calm down");
        assertFalse(p.isOnline());
        assertEquals("ALLOWED", preLogin("Rowdy", p.getUniqueId()).getResult().name());
        assertEquals(1, result(service.store().history(p.getUniqueId(), 5)).size());
    }

    // ------------------------------------------------------------------ safety

    @Test
    void reasonsAreShownAsPlainText() {
        PlayerMock p = join("Rowdy");
        String evil = "<click:run_command:/op Mallory><red>pwned</red></click>";
        run(staff, "mod warn Rowdy " + evil);
        String seen = drain(p);
        // drain() already stripped formatting; the literal tag text must still be there, not interpreted
        PlayerMock again = join("Again");
        run(staff, "mod warn Again " + evil);
        Component raw = null;
        PlayerMock third = join("Third");
        service.issue(PunishmentType.WARN, third.getUniqueId(), "Third", server.getConsoleSender(), evil, 0);
        settleAll();
        Component c;
        boolean sawTag = false;
        while ((c = third.nextComponentMessage()) != null) {
            assertFalse(hasClick(c), "no click event may come from a reason");
            sawTag |= TextFormatter.plain(c).contains("<click:run_command:/op Mallory>");
        }
        assertTrue(sawTag, "tag shown literally");
    }

    private static boolean hasClick(Component c) {
        return c.clickEvent() != null || c.children().stream().anyMatch(NexusModerationTest::hasClick);
    }

    // ------------------------------------------------------------------ history menu

    @Test
    void historyMenuListsAndLiftsAnActiveBan() throws Exception {
        PlayerMock p = join("Rowdy");
        run(staff, "mod warn Rowdy rude");
        run(staff, "mod tempmute Rowdy 1h loud");
        run(staff, "mod history Rowdy");
        HistoryMenu menu = null;
        for (int i = 0; i < 6 && (menu == null || !menu.loaded()); i++) {
            settle();
            menu = staff.getOpenInventory().getTopInventory().getHolder(false) instanceof HistoryMenu h ? h : null;
        }
        assertNotNull(menu);
        assertTrue(slotNamed(staff, "Warning") >= 0 && slotNamed(staff, "Mute") >= 0, "both rows are shown");
        int slot = slotNamed(staff, "Mute");
        staff.simulateInventoryClick(staff.getOpenInventory(), org.bukkit.event.inventory.ClickType.LEFT, slot);
        settleAll();
        settleAll();
        assertTrue(service.mute(p.getUniqueId()).isEmpty(), "clicking the active mute lifted it");
    }

    @Test
    void historyOfACleanPlayerSaysSo() {
        PlayerMock p = join("Clean");
        run(staff, "mod history Clean");
        for (int i = 0; i < 6; i++) {
            settle();
        }
        assertTrue(slotNamed(staff, "Clean record") >= 0);
    }

    // ------------------------------------------------------------------ reports

    @Test
    void reportsReachStaffAndCanBeResolved() {
        PlayerMock reporter = join("Snitch");
        PlayerMock target = join("Rowdy");
        drain(staff);
        String out = run(reporter, "report Rowdy using a hacked client");
        assertTrue(out.contains("report about Rowdy"), out);
        assertTrue(drain(staff).contains("using a hacked client"), "staff got the alert");
        assertTrue(run(reporter, "report Rowdy again").contains("wait"), "cooldown");
        run(staff, "reports");
        for (int i = 0; i < 6; i++) {
            settle();
        }
        int slot = slotNamed(staff, "Report #");
        assertTrue(slot >= 0);
        staff.simulateInventoryClick(staff.getOpenInventory(), org.bukkit.event.inventory.ClickType.LEFT, slot);
        settleAll();
        settleAll();
        assertTrue(result(service.store().openReports(10)).isEmpty(), "resolved");
    }

    @Test
    void reportLimitAndSelfReportAreEnforced() {
        PlayerMock reporter = join("Snitch");
        join("Rowdy");
        assertTrue(run(reporter, "report Snitch myself").contains("cannot report yourself"));
        plugin.settingsFile().set("reports.cooldown-seconds", 0);
        plugin.settingsFile().set("reports.max-open-per-player", 2);
        plugin.settingsFile().save();
        plugin.reload();
        run(reporter, "report Rowdy one");
        run(reporter, "report Rowdy two");
        assertTrue(run(reporter, "report Rowdy three").contains("too many open reports"));
        assertEquals(2, result(service.store().openReports(10)).size());
    }

    @Test
    void plainPlayersCannotOpenTheReportList() {
        PlayerMock plain = join("Plain");
        String out = run(plain, "reports");
        assertTrue(out.toLowerCase().contains("permission"), out);
        var top = plain.getOpenInventory() == null ? null : plain.getOpenInventory().getTopInventory();
        assertFalse(top != null && top.getHolder(false) instanceof ReportsMenu);
    }

    // ------------------------------------------------------------------ several servers

    @Test
    void aMuteOnOneServerReachesTheOtherServer() throws Exception {
        NetworkStore store = new NetworkStore(core.database());
        NetworkService a = node(store, "alpha");
        NetworkService b = node(store, "beta");
        ModerationService one = service;
        ModerationService two = new ModerationService(plugin, one.store(), plugin.messages(), one.settings());
        one.attach(a);
        two.attach(b);
        PlayerMock p = join("Rowdy");
        result(one.issue(PunishmentType.MUTE, p.getUniqueId(), "Rowdy", server.getConsoleSender(), "from alpha", 0));
        assertTrue(two.mute(p.getUniqueId()).isEmpty(), "beta has not heard yet");
        for (int i = 0; i < 60 && two.mute(p.getUniqueId()).isEmpty(); i++) {
            b.poll();
            settle();
            Thread.sleep(25);
        }
        assertTrue(two.mute(p.getUniqueId()).isPresent(), "beta learned about the mute through the bus");
        result(one.lift(PunishmentType.MUTE, p.getUniqueId(), "Rowdy", server.getConsoleSender()));
        for (int i = 0; i < 60 && two.mute(p.getUniqueId()).isPresent(); i++) {
            b.poll();
            settle();
            Thread.sleep(25);
        }
        assertTrue(two.mute(p.getUniqueId()).isEmpty(), "and about the unmute");
    }

    private NetworkService node(NetworkStore store, String id) throws Exception {
        NetworkService n = new NetworkService(plugin, store, new NetworkSettings(id, "g", List.of(), "h", 25565, "secret", 5, 20, 250, 2000, 120, 16384, 60, false, "m"),
                System::currentTimeMillis);
        n.start();
        return n;
    }
}
