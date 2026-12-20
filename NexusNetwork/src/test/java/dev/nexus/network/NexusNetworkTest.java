package dev.nexus.network;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Two (or three) NetworkService instances with different ids share one database, which is what two servers on one MySQL do.
 * The plugin's own service is the third. This tests the logic; two real servers are tested separately.
 */
class NexusNetworkTest {

    private ServerMock server;
    private NexusCore core;
    private NexusNetwork plugin;
    private NetworkStore store;
    private AtomicLong clock;

    static final String STRONG = "q7Vn2xLk9Pw4Zd8Rf3Ty6Hb1Jm5Cs0Ua";

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        // the plugin refuses to start without a strong secret, so the test server's config carries one
        java.io.File dir = new java.io.File(core.getDataFolder().getParentFile(), core.getDataFolder().getName().replace("NexusCore", "NexusNetwork"));
        assertTrue(dir.mkdirs());
        java.nio.file.Files.writeString(new java.io.File(dir, "config.yml").toPath(), "security:\n  secret: \"" + STRONG + "\"\n");
        plugin = MockBukkit.load(NexusNetwork.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        store = new NetworkStore(core.database());
        clock = new AtomicLong(System.currentTimeMillis());
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private NetworkService node(String id, String group, String secret) throws Exception {
        NetworkSettings s = new NetworkSettings(id, group, List.of("test"), "play-" + id + ".example", 25565, secret, 5, 20, 250, 2000, 120, 16384, 60, false, "maint");
        NetworkService n = new NetworkService(plugin, store, s, clock::get);
        n.start();
        return n;
    }

    // ------------------------------------------------------------------ registry

    @Test
    void serversRegisterAndShowTheirState() throws Exception {
        NetworkService a = node("alpha", "survival", "s3cret");
        NetworkService b = node("beta", "creative", "s3cret");
        var list = a.servers();
        assertTrue(list.stream().anyMatch(s -> s.id().equals("alpha") && s.online() && s.group().equals("survival")));
        assertTrue(list.stream().anyMatch(s -> s.id().equals("beta") && s.online() && s.tags().contains("test")));
        clock.addAndGet(25_000);
        a.heartbeat();
        assertTrue(a.server("alpha").orElseThrow().online());
        assertFalse(a.server("beta").orElseThrow().online(), "no heartbeat for 25 seconds: offline");
        b.heartbeat();
        assertTrue(a.server("beta").orElseThrow().online());
        b.stop();
        assertTrue(a.server("beta").isEmpty(), "a clean shutdown removes the server");
    }

    // ------------------------------------------------------------------ bus

    @Test
    void messagesReachTheTargetOnly() throws Exception {
        NetworkService a = node("alpha", "g1", "k");
        NetworkService b = node("beta", "g1", "k");
        NetworkService c = node("gamma", "g2", "k");
        List<String> gotB = new ArrayList<>();
        List<String> gotC = new ArrayList<>();
        b.subscribe("test.hello", false, (Message m) -> gotB.add(m.from() + ":" + m.payload()));
        c.subscribe("test.hello", false, (Message m) -> gotC.add(m.from() + ":" + m.payload()));
        assertTrue(a.publish("beta", "test.hello", "just beta"));
        assertEquals(1, b.poll());
        assertEquals(0, c.poll(), "gamma was not addressed");
        assertTrue(a.publish("*", "test.hello", "everyone"));
        b.poll();
        c.poll();
        assertTrue(a.publish("group:g2", "test.hello", "group two"));
        b.poll();
        c.poll();
        assertEquals(List.of("alpha:just beta", "alpha:everyone"), gotB);
        assertEquals(List.of("alpha:everyone", "alpha:group two"), gotC);
        assertEquals(0, a.poll(), "a server never receives its own messages");
        assertEquals(0, b.poll(), "and nothing is delivered twice");
    }

    @Test
    void aServerOnlySeesMessagesFromAfterItStarted() throws Exception {
        NetworkService a = node("alpha", "g", "k");
        a.publish("*", "test.old", "from the past");
        NetworkService late = node("late", "g", "k");
        AtomicInteger n = new AtomicInteger();
        late.subscribe("test.old", false, (Message m) -> n.incrementAndGet());
        assertEquals(0, late.poll());
        a.publish("*", "test.old", "new");
        assertEquals(1, late.poll());
    }

    @Test
    void requestsGetTheHandlersAnswerAndTimeOut() throws Exception {
        NetworkService a = node("alpha", "g", "k");
        NetworkService b = node("beta", "g", "k");
        b.subscribe("math.double", false, (m, n) -> String.valueOf(Integer.parseInt(m.payload()) * 2));
        b.subscribe("math.silent", false, (m, n) -> null);
        CompletableFuture<String> answer = a.request("beta", "math.double", "21", 5000);
        assertEquals(1, b.poll());
        assertEquals(1, a.poll());
        assertEquals("42", answer.get(2, TimeUnit.SECONDS));
        CompletableFuture<String> never = a.request("beta", "math.silent", "x", 200);
        b.poll();
        var e = assertThrows(ExecutionException.class, () -> never.get(2, TimeUnit.SECONDS));
        assertInstanceOf(TimeoutException.class, e.getCause());
        CompletableFuture<String> nobody = a.request("beta", "no.such.channel", "x", 150);
        b.poll();
        assertThrows(ExecutionException.class, () -> nobody.get(2, TimeUnit.SECONDS));
    }

    @Test
    void forgedAndWronglySignedMessagesAreDropped() throws Exception {
        NetworkService a = node("alpha", "g", "right-secret");
        NetworkService b = node("beta", "g", "right-secret");
        NetworkService evil = node("evil", "g", "wrong-secret");
        AtomicInteger got = new AtomicInteger();
        b.subscribe("cmd.run", false, (Message m) -> got.incrementAndGet());
        evil.publish("beta", "cmd.run", "give me op");
        assertEquals(0, b.poll());
        assertEquals(0, got.get());
        assertEquals(1, b.rejectedCount());
        assertTrue(b.recentRejections().get(0).contains("bad signature"));
        // an attacker with database access who copies a good message and edits the payload
        a.publish("beta", "cmd.run", "ok");
        assertEquals(1, b.poll());
        assertEquals(1, got.get());
        var db = core.database();
        db.update("UPDATE " + db.table("network_messages") + " SET payload = 'tampered' WHERE payload = 'ok'");
        // already consumed; send another and tamper before it is read
        a.publish("beta", "cmd.run", "second");
        db.update("UPDATE " + db.table("network_messages") + " SET payload = 'tampered' WHERE payload = 'second'");
        assertEquals(0, b.poll());
        assertEquals(1, got.get());
        assertEquals(2, b.rejectedCount());
    }

    @Test
    void replayedAndStaleMessagesAreDropped() throws Exception {
        NetworkService a = node("alpha", "g", "k");
        NetworkService b = node("beta", "g", "k");
        AtomicInteger got = new AtomicInteger();
        b.subscribe("pay.out", false, (Message m) -> got.incrementAndGet());
        a.publish("beta", "pay.out", "100");
        // copy the row: same signature, same nonce, a new database id
        var db = core.database();
        String t = db.table("network_messages");
        db.update("INSERT INTO " + t + " (from_server, to_target, channel, payload, nonce, reply_to, created_at, signature) "
                + "SELECT from_server, to_target, channel, payload, nonce, reply_to, created_at, signature FROM " + t);
        assertEquals(1, b.poll(), "the original is handled, the copy is not");
        assertEquals(1, got.get());
        assertTrue(b.recentRejections().get(0).contains("replayed"));
        // a message older than the allowed skew
        clock.addAndGet(5 * 60_000);
        NetworkService old = node("old", "g", "k");
        clock.addAndGet(-5 * 60_000);
        old.publish("beta", "pay.out", "late");
        clock.addAndGet(5 * 60_000);
        assertEquals(0, b.poll());
        assertTrue(b.recentRejections().stream().anyMatch(r -> r.contains("stale")));
    }

    @Test
    void oversizedPayloadsAreRefused() throws Exception {
        NetworkService a = node("alpha", "g", "k");
        int before = store.messageCount();
        assertFalse(a.publish("*", "x", "y".repeat(17000)));
        assertEquals(before, store.messageCount(), "nothing was written");
    }

    @Test
    void cacheInvalidationReachesOtherServers() throws Exception {
        NetworkService a = node("alpha", "g", "k");
        NetworkService b = node("beta", "g", "k");
        List<String> keys = new ArrayList<>();
        b.onInvalidate(keys::add);
        a.invalidate("economy:balance:Steve");
        b.poll();
        assertEquals(List.of("economy:balance:Steve"), keys);
    }

    @Test
    void housekeepingRemovesOldMessages() throws Exception {
        NetworkService a = node("alpha", "g", "k");
        a.publish("*", "x", "1");
        assertTrue(store.messageCount() > 0);
        clock.addAndGet(200_000);
        a.cleanup();
        assertEquals(0, store.messageCount());
    }

    // ------------------------------------------------------------------ locks

    @Test
    void aLockHasOneOwnerAtATimeAndExpires() throws Exception {
        NetworkService a = node("alpha", "g", "k");
        NetworkService b = node("beta", "g", "k");
        assertTrue(a.lock("interest-run", 60));
        assertFalse(b.lock("interest-run", 60), "alpha holds it");
        assertTrue(a.lock("interest-run", 60), "the holder may renew");
        assertTrue(a.unlock("interest-run"));
        assertTrue(b.lock("interest-run", 60));
        assertFalse(a.unlock("interest-run"), "only the owner can release");
        assertEquals(1, store.locks().size());
        // expiry uses the database clock; a lease with a tiny ttl runs out
        assertTrue(b.unlock("interest-run"));
        assertTrue(a.lock("short", 0));
        Thread.sleep(30);
        assertTrue(b.lock("short", 60), "an expired lease can be taken over");
    }

    @Test
    void onlyOneOfManyServersWinsALockRace() throws Exception {
        List<NetworkService> nodes = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            nodes.add(node("n" + i, "g", "k"));
        }
        ExecutorService ex = Executors.newFixedThreadPool(8);
        AtomicInteger winners = new AtomicInteger();
        List<Future<?>> fs = new ArrayList<>();
        for (NetworkService n : nodes) {
            fs.add(ex.submit(() -> {
                if (n.lock("race", 60)) {
                    winners.incrementAndGet();
                }
            }));
        }
        for (Future<?> f : fs) {
            f.get();
        }
        ex.shutdown();
        assertEquals(1, winners.get());
    }

    @Test
    void runOnceRunsTheJobOnOneServerPerPeriod() throws Exception {
        NetworkService a = node("alpha", "g", "k");
        NetworkService b = node("beta", "g", "k");
        AtomicInteger runs = new AtomicInteger();
        assertTrue(a.runOnce("daily-reset", 3600, runs::incrementAndGet));
        assertFalse(b.runOnce("daily-reset", 3600, runs::incrementAndGet));
        assertEquals(1, runs.get());
    }

    // ------------------------------------------------------------------ presence and transfer

    @Test
    void presenceFollowsAPlayerBetweenServers() throws Exception {
        NetworkService a = node("alpha", "g", "k");
        NetworkService b = node("beta", "g", "k");
        PlayerMock steve = server.addPlayer("Steve");
        a.playerJoined(steve);
        assertEquals("alpha", b.find("steve").orElseThrow().server());
        assertEquals(1, b.onlinePlayers().size());
        // he moves: joins beta before alpha has processed his quit
        b.playerJoined(steve);
        a.playerLeft(steve.getUniqueId());
        assertEquals("beta", a.find(steve.getUniqueId().toString()).orElseThrow().server(), "alpha's late quit does not erase beta's entry");
        b.playerLeft(steve.getUniqueId());
        assertTrue(b.find("Steve").isEmpty());
    }

    @Test
    void transferChecksTheTargetAndLeavesARecord() throws Exception {
        NetworkService a = node("alpha", "g", "k");
        NetworkService b = node("beta", "g", "k");
        PlayerMock steve = server.addPlayer("Steve");
        assertEquals(NetworkService.TransferResult.UNKNOWN_SERVER, a.prepareTransfer(steve, "nowhere"));
        assertEquals(NetworkService.TransferResult.SAME_SERVER, a.prepareTransfer(steve, "alpha"));
        b.setMaintenance("beta", true);
        assertEquals(NetworkService.TransferResult.MAINTENANCE, a.prepareTransfer(steve, "beta"));
        b.setMaintenance("beta", false);
        clock.addAndGet(30_000);
        assertEquals(NetworkService.TransferResult.SERVER_OFFLINE, a.prepareTransfer(steve, "beta"), "no heartbeat");
        b.heartbeat();
        a.prepareTransfer(steve, "beta");
        assertEquals("alpha", b.arrivedFrom(steve.getUniqueId()).orElseThrow(), "the target is told who is coming");
        assertTrue(b.arrivedFrom(steve.getUniqueId()).isEmpty(), "the record is used up");
        a.prepareTransfer(steve, "beta");
        clock.addAndGet(60_000);
        assertTrue(b.arrivedFrom(steve.getUniqueId()).isEmpty(), "an old record expires");
    }

    // ------------------------------------------------------------------ maintenance and commands

    @Test
    void maintenanceCanBeSwitchedRemotelyOverTheBus() throws Exception {
        NetworkService a = node("alpha", "g", "k");
        NetworkService b = node("beta", "g", "k");
        AtomicInteger notified = new AtomicInteger();
        b.onMaintenanceChange(on -> notified.incrementAndGet());
        assertTrue(a.setMaintenance("beta", true));
        assertFalse(b.maintenance());
        b.poll();
        assertTrue(b.maintenance());
        assertEquals(1, notified.get());
        assertTrue(a.server("beta").orElseThrow().maintenance());
        assertFalse(a.setMaintenance("nowhere", true));
    }

    @Test
    void theRunningPluginRegistersItselfAndEnforcesMaintenance() throws Exception {
        NetworkService mine = plugin.network();
        assertTrue(mine.server(mine.serverId()).isPresent());
        assertTrue(core.capabilities().has("network.bus"));
        assertTrue(core.adminSections().all().stream().anyMatch(s -> s.id().equals("network")));
        PlayerMock op = server.addPlayer("Admin");
        op.setOp(true);
        mine.setMaintenance(mine.serverId(), true);
        var event = new org.bukkit.event.player.PlayerLoginEvent(server.addPlayer("Late"), "localhost", java.net.InetAddress.getLoopbackAddress());
        plugin.onLogin(event);
        assertEquals(org.bukkit.event.player.PlayerLoginEvent.Result.KICK_OTHER, event.getResult());
        var okEvent = new org.bukkit.event.player.PlayerLoginEvent(op, "localhost", java.net.InetAddress.getLoopbackAddress());
        plugin.onLogin(okEvent);
        assertEquals(org.bukkit.event.player.PlayerLoginEvent.Result.ALLOWED, okEvent.getResult(), "staff may join");
    }

    @Test
    void commandsListFindAndAreProtected() throws Exception {
        PlayerMock op = server.addPlayer("Admin");
        op.setOp(true);
        PlayerMock p = server.addPlayer("Steve");
        op.performCommand("network list");
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < 100 && !out.toString().contains("Servers:"); i++) {
            server.getScheduler().performTicks(2);
            Component c;
            while ((c = op.nextComponentMessage()) != null) {
                out.append(TextFormatter.plain(c)).append('\n');
            }
            Thread.sleep(50);
        }
        assertTrue(out.toString().contains("Servers:"), out.toString());
        p.performCommand("network maintenance on");
        server.getScheduler().waitAsyncTasksFinished();
        assertFalse(plugin.network().maintenance(), "players cannot switch maintenance");
        p.performCommand("network broadcast hi");
        server.getScheduler().waitAsyncTasksFinished();
        assertEquals(0, plugin.network().store().messageCount(), "players cannot broadcast");
    }
}
