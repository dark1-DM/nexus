package dev.nexus.mentors;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.progress.NexusProgressEvent;
import dev.nexus.core.progress.ProgressType;
import dev.nexus.friends.NexusFriends;
import dev.nexus.mentors.menu.BrowserMenu;
import dev.nexus.mentors.menu.MentorMenu;
import dev.nexus.mentors.menu.QueueMenu;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.net.InetSocketAddress;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class NexusMentorsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusFriends friends;
    private NexusMentors plugin;
    private MentorService service;
    private final AtomicLong clock = new AtomicLong(System.currentTimeMillis());
    private int next = 1;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        friends = MockBukkit.load(NexusFriends.class);
        plugin = MockBukkit.load(NexusMentors.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        plugin.settingsFile().set("mentor.min-playtime-hours", 0);
        plugin.service().update(MentorSettings.from(plugin.settingsFile()));
        service = new MentorService(plugin, core, new MentorStore(core.database()), plugin.settingsFile(), plugin.messages(), MentorSettings.from(plugin.settingsFile()), clock::get);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        for (int i = 0; i < 4; i++) {
            assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(2);
        }
    }

    private <T> T result(CompletableFuture<T> f) {
        for (int i = 0; i < 10 && !f.isDone(); i++) {
            settle();
        }
        assertTrue(f.isDone());
        T v = f.join();
        settle();
        return v;
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        p.setAddress(new InetSocketAddress("10.0.0." + next++, 25565));
        settle();
        service.load(p);
        plugin.service().load(p);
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

    private PlayerMock mentor(String name) {
        PlayerMock m = join(name);
        assertEquals(MentorService.Result.OK, result(service.apply(m)));
        return m;
    }

    private void pair(PlayerMock mentor, PlayerMock mentee) {
        assertEquals(MentorService.Result.QUEUED, result(service.request(mentee)));
        assertEquals(MentorService.Result.OK, result(service.accept(mentor, mentee.getUniqueId())));
    }

    // ---- becoming a mentor ----

    @Test
    void enoughPlaytimeMakesAMentorAtOnce() {
        PlayerMock m = join("Max");
        assertEquals(MentorService.Result.OK, result(service.apply(m)));
        assertTrue(service.isActiveMentor(m.getUniqueId()));
        assertEquals(MentorService.Result.ALREADY, result(service.apply(m)));
    }

    @Test
    void tooLittlePlaytimeIsRefused() {
        plugin.settingsFile().set("mentor.min-playtime-hours", 1000);
        service.update(MentorSettings.from(plugin.settingsFile()));
        PlayerMock m = join("Max");
        assertEquals(MentorService.Result.TOO_NEW, result(service.apply(m)));
        assertFalse(service.isActiveMentor(m.getUniqueId()));
    }

    @Test
    void staffApprovalModeKeepsTheApplicationPending() {
        plugin.settingsFile().set("mentor.auto-approve", false);
        service.update(MentorSettings.from(plugin.settingsFile()));
        PlayerMock staff = join("Cy");
        staff.addAttachment(plugin, "nexusmentors.staff", true);
        PlayerMock m = join("Max");
        assertEquals(MentorService.Result.PENDING, result(service.apply(m)));
        assertTrue(drain(staff).contains("applied as mentor"));
        assertFalse(service.isActiveMentor(m.getUniqueId()));
        assertEquals(MentorService.Result.OK, result(service.setMentorState(m.getUniqueId(), "Max", true)));
        assertTrue(service.isActiveMentor(m.getUniqueId()));
        assertEquals(1, result(service.store().profiles("ACTIVE")).size());
    }

    @Test
    void revokingEndsThePairsAndBlocksANewApplication() {
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        pair(m, n);
        assertEquals(MentorService.Result.OK, result(service.setMentorState(m.getUniqueId(), "Max", false)));
        assertTrue(service.pairOfMentee(n.getUniqueId()).isEmpty());
        assertEquals(MentorService.Result.NOT_MENTOR, result(service.apply(m)));
        assertEquals(MentorService.Result.NOT_MENTOR, result(service.accept(m, n.getUniqueId())));
    }

    // ---- queue and pairing ----

    @Test
    void aNewPlayerAsksAndAMentorTakesThemOn() {
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        pair(m, n);
        assertEquals(m.getUniqueId(), service.pairOfMentee(n.getUniqueId()).orElseThrow().mentor());
        assertEquals(1, service.pairsOfMentor(m.getUniqueId()).size());
        assertTrue(drain(n).contains("is your mentor"));
        assertEquals(MentorService.Result.ALREADY, result(service.request(n)));
    }

    @Test
    void mentorsCannotAskAndOldPlayersCannotAsk() {
        PlayerMock m = mentor("Max");
        assertEquals(MentorService.Result.IS_MENTOR, result(service.request(m)));
        plugin.settingsFile().set("mentee.max-playtime-hours", 1);
        service.update(new MentorSettings(true, 0, 0, 10, 3, 50, 48, 5, true, false, true, 200, List.of()));
        PlayerMock n = join("Nia");
        assertEquals(MentorService.Result.NOT_NEWBIE, result(service.request(n)));
    }

    @Test
    void theQueueHasALimit() {
        service.update(new MentorSettings(true, 0, 5, 10, 3, 2, 48, 5, true, false, true, 200, List.of()));
        assertEquals(MentorService.Result.QUEUED, result(service.request(join("A1"))));
        assertEquals(MentorService.Result.QUEUED, result(service.request(join("A2"))));
        assertEquals(MentorService.Result.FULL_QUEUE, result(service.request(join("A3"))));
    }

    @Test
    void aMentorHasALimitOfMentees() {
        service.update(new MentorSettings(true, 0, 5, 10, 1, 50, 48, 5, true, false, true, 200, List.of()));
        PlayerMock m = mentor("Max");
        pair(m, join("Nia"));
        PlayerMock o = join("Olu");
        result(service.request(o));
        assertEquals(MentorService.Result.MENTOR_FULL, result(service.accept(m, o.getUniqueId())));
    }

    @Test
    void notQueuedMeansNoPair() {
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        assertEquals(MentorService.Result.NOT_QUEUED, result(service.accept(m, n.getUniqueId())));
        result(service.request(n));
        result(service.cancelRequest(n));
        assertEquals(MentorService.Result.NOT_QUEUED, result(service.accept(m, n.getUniqueId())));
    }

    @Test
    void twoMentorsCannotTakeTheSamePlayer() {
        PlayerMock a = mentor("Max");
        PlayerMock b = mentor("Mia");
        PlayerMock n = join("Nia");
        result(service.request(n));
        var first = service.accept(a, n.getUniqueId());
        var second = service.accept(b, n.getUniqueId());
        var r1 = result(first);
        var r2 = result(second);
        assertEquals(1, (r1 == MentorService.Result.OK ? 1 : 0) + (r2 == MentorService.Result.OK ? 1 : 0));
    }

    @Test
    void accountsOnOneAddressAreNeverPaired() {
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        n.setAddress(new InetSocketAddress(m.getAddress().getAddress(), 25566));
        result(service.request(n));
        assertEquals(MentorService.Result.SAME_ADDRESS, result(service.accept(m, n.getUniqueId())));
    }

    @Test
    void aBlockedPlayerCannotBeTakenOn() {
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        result(friends.service().block(n.getUniqueId(), m.getUniqueId(), "Max"));
        result(service.request(n));
        assertEquals(MentorService.Result.BLOCKED, result(service.accept(m, n.getUniqueId())));
    }

    @Test
    void autoMatchPairsAtOnce() {
        service.update(new MentorSettings(true, 0, 5, 10, 3, 50, 48, 5, true, true, true, 200, List.of()));
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        assertEquals(MentorService.Result.OK, result(service.request(n)));
        assertTrue(service.pairOfMentee(n.getUniqueId()).isPresent());
        assertNotNull(m);
    }

    @Test
    void endingStopsTheChatAndTheSamePairNeverReturns() {
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        pair(m, n);
        assertEquals(MentorService.Result.OK, result(service.stop(n, null)));
        assertTrue(drain(m).contains("ended the mentoring"));
        assertEquals(MentorService.Result.NOT_PAIRED, service.chat(m, "hello"));
        result(service.request(n));
        assertEquals(MentorService.Result.BEFORE, result(service.accept(m, n.getUniqueId())));
    }

    @Test
    void aMentorWithSeveralMenteesNamesWhichToEnd() {
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        PlayerMock o = join("Olu");
        pair(m, n);
        pair(m, o);
        assertEquals(MentorService.Result.NOT_PAIRED, result(service.stop(m, null)));
        assertEquals(MentorService.Result.OK, result(service.stop(m, o.getUniqueId())));
        assertEquals(1, service.pairsOfMentor(m.getUniqueId()).size());
    }

    // ---- chat and reports ----

    @Test
    void chatReachesOnlyThePairAndStaffWithSpy() {
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        PlayerMock other = join("Zed");
        PlayerMock spy = join("Spy");
        spy.addAttachment(plugin, "nexusmentors.spy", true);
        pair(m, n);
        drain(m);
        drain(n);
        assertEquals(MentorService.Result.OK, service.chat(n, "hello there"));
        assertTrue(drain(m).contains("hello there"));
        assertTrue(drain(n).contains("hello there"));
        assertEquals("", drain(other));
        assertTrue(drain(spy).contains("hello there"));
    }

    @Test
    void chatIsPlainTextOnly() {
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        pair(m, n);
        drain(m);
        service.chat(n, "<red>hi</red> <click:run_command:'/op Nia'>x</click> §cred");
        String got = drain(m);
        assertTrue(got.contains("<red>hi</red>"), got);
        assertTrue(got.contains("<click:run_command"), got);
        assertFalse(got.contains("§"));
        assertEquals(MentorService.Result.EMPTY, service.chat(n, "   "));
        assertEquals(MentorService.Result.TOO_LONG, service.chat(n, "x".repeat(300)));
    }

    @Test
    void aBlockingMenteeHearsNothingFromTheMentor() {
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        pair(m, n);
        result(friends.service().block(n.getUniqueId(), m.getUniqueId(), "Max"));
        drain(n);
        service.chat(m, "ping");
        assertFalse(drain(n).contains("ping"));
    }

    @Test
    void aReportIsStoredAndTheStaffIsTold() {
        PlayerMock staff = join("Cy");
        staff.addAttachment(plugin, "nexusmentors.staff", true);
        PlayerMock n = join("Nia");
        assertEquals(MentorService.Result.OK, result(service.report(n, "my mentor asked for my address")));
        assertEquals(1, result(service.store().reportCount()));
        assertTrue(drain(staff).contains("mentor report"));
        assertEquals(MentorService.Result.EMPTY, result(service.report(n, "  ")));
    }

    // ---- milestones ----

    private void rewards() {
        plugin.settingsFile().set("milestones.zombies.mentee.xp", 100);
        plugin.settingsFile().set("milestones.zombies.mentor.xp", 70);
        plugin.settingsFile().set("milestones.zombies.amount", 3);
        plugin.settingsFile().set("milestones.first-hour.amount", 1);
        plugin.settingsFile().set("milestones.first-hour.mentee.money", 0);
        plugin.settingsFile().set("milestones.first-hour.mentor.money", 0);
        plugin.settingsFile().set("milestones.first-hour.mentee.xp", 10);
        plugin.settingsFile().set("milestones.first-hour.mentor.xp", 5);
        service.update(MentorSettings.from(plugin.settingsFile()));
    }

    private void kill(PlayerMock p, int n) {
        for (int i = 0; i < n; i++) {
            service.progress(p, ProgressType.MOB_KILL, "zombie", 1);
        }
        settle();
    }

    @Test
    void progressMilestonePaysBothOnce() {
        rewards();
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        pair(m, n);
        kill(n, 2);
        assertEquals(0, n.getTotalExperience());
        kill(n, 1);
        assertEquals(100, n.getTotalExperience());
        assertEquals(70, m.getTotalExperience());
        kill(n, 10);
        assertEquals(100, n.getTotalExperience());
        assertEquals(70, m.getTotalExperience());
    }

    @Test
    void otherKindsOfProgressDoNotCount() {
        rewards();
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        pair(m, n);
        for (int i = 0; i < 10; i++) {
            service.progress(n, ProgressType.MOB_KILL, "skeleton", 1);
            service.progress(n, ProgressType.BLOCK_BREAK, "stone", 1);
        }
        settle();
        assertEquals(0, n.getTotalExperience());
    }

    @Test
    void theNewPlayerIsPaidOncePerMilestoneEvenWithANewMentor() {
        rewards();
        PlayerMock m1 = mentor("Max");
        PlayerMock m2 = mentor("Mia");
        PlayerMock n = join("Nia");
        pair(m1, n);
        kill(n, 3);
        assertEquals(100, n.getTotalExperience());
        result(service.stop(n, null));
        pair(m2, n);
        kill(n, 3);
        assertEquals(100, n.getTotalExperience());
        assertEquals(0, m2.getTotalExperience());
    }

    @Test
    void theMentorDailyCapStopsTheirShareOnly() {
        rewards();
        plugin.settingsFile().set("mentor.daily-reward-cap", 1);
        plugin.settingsFile().set("milestones.skeleton.type", "progress");
        plugin.settingsFile().set("milestones.skeleton.progress", "MOB_KILL");
        plugin.settingsFile().set("milestones.skeleton.key", "skeleton");
        plugin.settingsFile().set("milestones.skeleton.amount", 1);
        plugin.settingsFile().set("milestones.skeleton.mentee.xp", 10);
        plugin.settingsFile().set("milestones.skeleton.mentor.xp", 5);
        service.update(MentorSettings.from(plugin.settingsFile()));
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        pair(m, n);
        kill(n, 3);
        assertEquals(70, m.getTotalExperience());
        service.progress(n, ProgressType.MOB_KILL, "skeleton", 1);
        settle();
        assertEquals(110, n.getTotalExperience(), "both milestones paid the new player");
        assertEquals(70, m.getTotalExperience(), "the mentor hit the cap for the day");
    }

    @Test
    void anOfflineMentorIsPaidWhenTheyReturn() {
        rewards();
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        pair(m, n);
        UUID id = m.getUniqueId();
        m.disconnect();
        settle();
        service.unload(id);
        kill(n, 3);
        assertEquals(100, n.getTotalExperience());
        PlayerMock back = new PlayerMock(server, "Max", id);
        server.addPlayer(back);
        settle();
        service.load(back);
        settle();
        assertEquals(70, back.getTotalExperience());
        service.load(back);
        settle();
        assertEquals(70, back.getTotalExperience(), "paid only once");
    }

    @Test
    void playtimeMilestonesAndGraduation() throws Exception {
        rewards();
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        service.update(new MentorSettings(true, 0, 5, 0, 3, 50, 48, 5, false, false, true, 200,
                MentorSettings.from(plugin.settingsFile()).milestones()));
        assertEquals(MentorService.Result.QUEUED, result(service.request(n)));
        var matched = result(service.store().match(m.getUniqueId(), "Max", n.getUniqueId(), "Nia", clock.get(), -7200, 3, true));
        assertEquals(MentorStore.Match.OK, matched.result());
        service.load(n);
        service.load(m);
        settle();
        service.tick();
        settle();
        assertEquals(10, n.getTotalExperience(), "first hour milestone");
        assertEquals(5, m.getTotalExperience());
        assertTrue(drain(n).contains("on your own"), "graduated because the limit is 0 hours");
        assertTrue(service.pairOfMentee(n.getUniqueId()).isEmpty());
        assertEquals(0, result(service.store().activeCount()));
    }

    @Test
    void progressCountersSurviveALeaveAndRejoin() {
        rewards();
        plugin.settingsFile().set("milestones.zombies.amount", 4);
        service.update(MentorSettings.from(plugin.settingsFile()));
        PlayerMock m = mentor("Max");
        PlayerMock n = join("Nia");
        pair(m, n);
        kill(n, 3);
        UUID id = n.getUniqueId();
        service.unload(id);
        settle();
        PlayerMock again = n;
        service.load(again);
        settle();
        kill(again, 1);
        assertEquals(100, again.getTotalExperience());
    }

    // ---- commands and menus ----

    @Test
    void commandsMenusAndPlaceholders() {
        PlayerMock m = join("Max");
        PlayerMock n = join("Nia");
        m.performCommand("mentor apply");
        settle();
        assertTrue(plugin.service().isActiveMentor(m.getUniqueId()));
        n.performCommand("mentor request");
        settle();
        assertTrue(drain(m).contains("is looking for a mentor"));
        m.performCommand("mentor queue");
        assertTrue(m.getOpenInventory().getTopInventory().getHolder() instanceof QueueMenu);
        settle();
        m.closeInventory();
        m.performCommand("mentor accept Nia");
        settle();
        assertTrue(plugin.service().pairOfMentee(n.getUniqueId()).isPresent());
        n.performCommand("mentor chat thanks");
        assertTrue(drain(m).contains("thanks"));
        m.performCommand("mentor status");
        assertTrue(drain(m).contains("You mentor Nia"));
        n.performCommand("mentor");
        assertTrue(n.getOpenInventory().getTopInventory().getHolder() instanceof MentorMenu);
        n.closeInventory();
        n.performCommand("mentor browse");
        assertTrue(n.getOpenInventory().getTopInventory().getHolder() instanceof BrowserMenu);
        assertEquals("mentee", core.placeholders().resolve(n, "mentors_role"));
        assertEquals("1", core.placeholders().resolve(m, "mentors_mentees"));
    }

    @Test
    void staffCommandsNeedThePermission() {
        PlayerMock m = join("Max");
        m.performCommand("mentor approve Max");
        settle();
        assertFalse(plugin.service().isActiveMentor(m.getUniqueId()));
        m.addAttachment(plugin, "nexusmentors.staff", true);
        m.performCommand("mentor approve Max");
        settle();
        settle();
        assertTrue(plugin.service().store().profile(m.getUniqueId()).join().isPresent());
    }
}
