package dev.nexus.votes;

import com.google.gson.JsonObject;
import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.votes.menu.VoteMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class NexusVotesTest {

    private static final long DAY = 86_400_000L;

    private ServerMock server;
    private NexusCore core;
    private NexusVotes plugin;
    private VoteService service;
    private final AtomicLong clock = new AtomicLong(System.currentTimeMillis());

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusVotes.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        service = newService();
    }

    private VoteService newService() throws Exception {
        return new VoteService(plugin, core, new VoteStore(core.database()), plugin.settingsFile(), plugin.messages(), VoteSettings.from(plugin.settingsFile()), clock::get);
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

    private Vote vote(String name, String site, long ago) {
        return Vote.of(name, site, "10.0.0." + Math.abs(name.hashCode() % 200), clock.get() - ago);
    }

    private static int count(PlayerMock p, Material m) {
        int n = 0;
        for (ItemStack i : p.getInventory().getContents()) {
            if (i != null && i.getType() == m) {
                n += i.getAmount();
            }
        }
        return n;
    }

    // ---- ingest ----

    @Test
    void aVoteIsQueuedOnceAndResendsAreIgnored() {
        Vote v = vote("Alex", "list-a", 1000);
        assertEquals(VoteService.Ingest.QUEUED, result(service.ingest(v)));
        assertEquals(VoteService.Ingest.DUPLICATE, result(service.ingest(v)));
        assertEquals(1, result(service.store().queuedFor("alex")));
    }

    @Test
    void badNamesOldAndFutureVotesAreRefused() {
        assertEquals(VoteService.Ingest.INVALID, result(service.ingest(Vote.of("bad;name", "a", "", clock.get()))));
        assertEquals(VoteService.Ingest.INVALID, result(service.ingest(Vote.of("Alex", "", "", clock.get()))));
        assertEquals(VoteService.Ingest.TOO_OLD, result(service.ingest(Vote.of("Alex", "a", "", clock.get() - 8 * DAY))));
        assertEquals(VoteService.Ingest.FUTURE, result(service.ingest(Vote.of("Alex", "a", "", clock.get() + 3_600_000L))));
        assertEquals(0, result(service.store().queuedTotal()));
    }

    // ---- delivery ----

    @Test
    void anOnlinePlayerIsPaidAtOnce() {
        PlayerMock p = join("Alex");
        assertEquals(VoteService.Ingest.QUEUED, result(service.ingest(vote("Alex", "list-a", 1000))));
        assertEquals(1, count(p, Material.DIAMOND));
        assertEquals(0, result(service.store().queuedTotal()));
        assertEquals(1, service.total(p.getUniqueId()));
        assertTrue(drain(p).contains("Thanks for voting"));
    }

    @Test
    void anOfflineVoteWaitsForTheJoin() {
        result(service.ingest(vote("Alex", "list-a", 1000)));
        assertEquals(1, result(service.store().queuedFor("alex")));
        PlayerMock p = join("Alex");
        server.getScheduler().performTicks(70);
        settle();
        assertEquals(1, count(p, Material.DIAMOND));
        assertEquals(0, result(service.store().queuedFor("alex")));
    }

    @Test
    void theNameMatchIgnoresCase() {
        result(service.ingest(vote("aLeX", "list-a", 1000)));
        PlayerMock p = join("Alex");
        result(service.deliver(p));
        assertEquals(1, count(p, Material.DIAMOND));
    }

    @Test
    void twoServersCannotPayTheSameVote() throws Exception {
        VoteService other = newService();
        result(service.ingest(vote("Alex", "list-a", 1000)));
        PlayerMock p = join("Alex");
        var a = service.deliver(p);
        var b = other.deliver(p);
        var da = result(a);
        var db = result(b);
        assertEquals(1, da.size() + db.size());
        assertEquals(1, count(p, Material.DIAMOND));
    }

    @Test
    void severalVotesAreAllPaidAndCounted() {
        PlayerMock p = join("Alex");
        for (String site : new String[]{"a", "b", "c"}) {
            result(service.ingest(vote("Alex", site, 1000)));
        }
        assertEquals(3, count(p, Material.DIAMOND));
        assertEquals(3, service.total(p.getUniqueId()));
    }

    // ---- streak and month ----

    @Test
    void theStreakGrowsPerDayAndBreaksOnAGap() throws Exception {
        PlayerMock p = join("Alex");
        var s = newService();
        long base = clock.get();
        result(s.store().enqueue(Vote.of("Alex", "a", "", base - 3 * DAY), base));
        result(s.store().enqueue(Vote.of("Alex", "a", "", base - 2 * DAY), base));
        result(s.store().enqueue(Vote.of("Alex", "a", "", base - DAY), base));
        var list = result(s.deliver(p));
        assertEquals(3, list.size());
        assertEquals(3, list.get(2).streak());
        assertTrue(list.get(2).streakMilestone());
        result(s.store().enqueue(Vote.of("Alex", "b", "", base - 10), base));
        assertEquals(4, result(s.deliver(p)).get(0).streak());
        result(s.store().enqueue(Vote.of("Alex", "c", "", base - 20), base));
        assertEquals(4, result(s.deliver(p)).get(0).streak(), "a second vote on the same day does not extend the streak");
        clock.addAndGet(5 * DAY);
        result(s.store().enqueue(Vote.of("Alex", "a", "", clock.get() - 10), clock.get()));
        assertEquals(1, result(s.deliver(p)).get(0).streak());
        assertEquals(4, result(s.store().streak(p.getUniqueId())).orElseThrow().best());
    }

    @Test
    void aLateVoteOfAnEarlierDayLeavesTheStreakAlone() throws Exception {
        PlayerMock p = join("Alex");
        long base = clock.get();
        result(service.store().enqueue(Vote.of("Alex", "a", "", base - 10), base));
        assertEquals(1, result(service.deliver(p)).get(0).streak());
        result(service.store().enqueue(Vote.of("Alex", "b", "", base - 3 * DAY), base));
        assertEquals(1, result(service.deliver(p)).get(0).streak());
    }

    @Test
    void monthlyCountsRestartInANewMonth() throws Exception {
        PlayerMock p = join("Alex");
        long base = clock.get();
        result(service.store().enqueue(Vote.of("Alex", "a", "", base - 40 * DAY), base));
        result(service.store().enqueue(Vote.of("Alex", "b", "", base - 10), base));
        var list = result(service.deliver(p));
        assertEquals(2, list.get(1).stats().total());
        assertEquals(1, list.get(1).stats().monthCount());
    }

    // ---- guard against farming ----

    @Test
    void theAddressLimitBlocksTheExtraVotes() {
        PlayerMock p = join("Alex");
        for (int i = 0; i < 5; i++) {
            result(service.ingest(Vote.of("Alex", "site" + i, "9.9.9.9", clock.get() - 1000 - i)));
        }
        assertEquals(3, count(p, Material.DIAMOND));
        assertEquals(2, result(service.store().count("BLOCKED")));
        assertEquals(3, result(service.store().count("PAID")));
    }

    // ---- goals ----

    @Test
    void aGoalIsPaidOnceForTheServer() {
        plugin.settingsFile().set("goals.2.commands", java.util.List.of("say goal {goal} reached"));
        plugin.settingsFile().set("goals.2.broadcast", java.util.List.of("goal {goal}"));
        service.update(VoteSettings.from(plugin.settingsFile()));
        PlayerMock p = join("Alex");
        PlayerMock q = join("Bo");
        for (String site : new String[]{"a", "b", "c"}) {
            result(service.ingest(vote("Alex", site, 500)));
        }
        result(service.ingest(vote("Bo", "a", 500)));
        long goalMessages = 0;
        String seen = drain(q);
        for (String line : seen.split("\n")) {
            if (line.contains("goal 2")) {
                goalMessages++;
            }
        }
        assertEquals(1, goalMessages);
    }

    // ---- receiver ----

    private static final String TOKEN = "s3cret-token";

    private VoteReceiver receiver() throws IOException {
        VoteReceiver r = new VoteReceiver(java.util.logging.Logger.getLogger("votes-test"), TOKEN, service);
        r.start("127.0.0.1", 0);
        return r;
    }

    private static String sign(String payload, String token) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(token.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return Base64.getEncoder().encodeToString(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
    }

    private String send(int port, String user, String token, boolean wrongChallenge, long timestamp) throws Exception {
        try (Socket s = new Socket("127.0.0.1", port)) {
            s.setSoTimeout(5000);
            var in = new java.io.BufferedReader(new java.io.InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
            String hello = in.readLine();
            assertTrue(hello.startsWith("VOTIFIER 2 "));
            String challenge = wrongChallenge ? "nope" : hello.substring("VOTIFIER 2 ".length());
            JsonObject payload = new JsonObject();
            payload.addProperty("serviceName", "list-a");
            payload.addProperty("username", user);
            payload.addProperty("address", "1.2.3.4");
            payload.addProperty("timestamp", timestamp);
            payload.addProperty("challenge", challenge);
            String text = payload.toString();
            JsonObject env = new JsonObject();
            env.addProperty("payload", text);
            env.addProperty("signature", sign(text, token));
            byte[] body = env.toString().getBytes(StandardCharsets.UTF_8);
            DataOutputStream out = new DataOutputStream(s.getOutputStream());
            out.writeShort(0x733A);
            out.writeShort(body.length);
            out.write(body);
            out.flush();
            return in.readLine();
        }
    }

    @Test
    void aSignedVoteOverTheSocketIsQueued() throws Exception {
        try (VoteReceiver r = receiver()) {
            String answer = send(r.port(), "Alex", TOKEN, false, System.currentTimeMillis());
            assertTrue(answer.contains("\"ok\""), answer);
        }
        settle();
        assertEquals(1, result(service.store().queuedFor("alex")));
    }

    @Test
    void aForgedSignatureIsRefused() throws Exception {
        try (VoteReceiver r = receiver()) {
            String answer = send(r.port(), "Alex", "other-token", false, System.currentTimeMillis());
            assertTrue(answer.contains("error") && answer.contains("Signature"), answer);
        }
        settle();
        assertEquals(0, result(service.store().queuedTotal()));
    }

    @Test
    void aWrongChallengeIsRefused() throws Exception {
        try (VoteReceiver r = receiver()) {
            String answer = send(r.port(), "Alex", TOKEN, true, System.currentTimeMillis());
            assertTrue(answer.contains("Challenge"), answer);
        }
        assertEquals(0, result(service.store().queuedTotal()));
    }

    @Test
    void aResentVoteIsAnsweredOkButQueuedOnce() throws Exception {
        long t = System.currentTimeMillis() - 5000;
        try (VoteReceiver r = receiver()) {
            assertTrue(send(r.port(), "Alex", TOKEN, false, t).contains("ok"));
            assertTrue(send(r.port(), "Alex", TOKEN, false, t).contains("ok"));
        }
        settle();
        assertEquals(1, result(service.store().queuedTotal()));
    }

    @Test
    void garbageAndOversizedInputAreDropped() throws Exception {
        try (VoteReceiver r = receiver()) {
            try (Socket s = new Socket("127.0.0.1", r.port())) {
                s.setSoTimeout(5000);
                var in = new java.io.BufferedReader(new java.io.InputStreamReader(s.getInputStream()));
                in.readLine();
                s.getOutputStream().write(new byte[]{1, 2, 3, 4, 5});
                s.getOutputStream().flush();
                String line = in.readLine();
                assertTrue(line == null || line.contains("error"));
            }
            try (Socket s = new Socket("127.0.0.1", r.port())) {
                s.setSoTimeout(5000);
                var in = new java.io.BufferedReader(new java.io.InputStreamReader(s.getInputStream()));
                in.readLine();
                DataOutputStream out = new DataOutputStream(s.getOutputStream());
                out.writeShort(0x733A);
                out.writeShort(60000);
                out.flush();
                String line = in.readLine();
                assertTrue(line == null || line.contains("Bad length"), String.valueOf(line));
            }
            assertTrue(send(r.port(), "Alex", TOKEN, false, System.currentTimeMillis()).contains("ok"), "the listener keeps working");
        }
    }

    @Test
    void theReceiverStartsFromThePluginAndWritesATokenOnFirstStart() {
        assertNotNull(plugin.receiver());
        assertFalse(plugin.settingsFile().getString("listener.token", "").isBlank());
    }

    // ---- bridge, menu, commands ----

    @Test
    void theVotifierBridgeTakesEventsOfAnotherVotePlugin() {
        assertTrue(VotifierBridge.register(plugin, plugin.service()));
        server.getPluginManager().callEvent(new com.vexsoftware.votifier.model.VotifierEvent(
                new com.vexsoftware.votifier.model.Vote("Alex", "bridge-list", "5.5.5.5", String.valueOf(System.currentTimeMillis() - 100))));
        settle();
        assertEquals(1, result(plugin.service().store().queuedFor("alex")));
    }

    @Test
    void timesInSecondsAreRead() {
        assertEquals(1_700_000_000_000L, VotifierBridge.parseTime("1700000000"));
        assertEquals(1_700_000_000_000L, VotifierBridge.parseTime("1700000000000"));
    }

    @Test
    void commandsMenuAndPlaceholders() {
        PlayerMock p = join("Alex");
        p.performCommand("vote");
        assertTrue(p.getOpenInventory().getTopInventory().getHolder() instanceof VoteMenu);
        p.closeInventory();
        p.performCommand("vote links");
        assertTrue(drain(p).contains("Example list"));
        PlayerMock staff = join("Cy");
        staff.addAttachment(plugin, "nexusvotes.admin", true);
        staff.performCommand("vote test Alex site-x");
        settle();
        assertEquals(1, count(p, Material.DIAMOND));
        p.performCommand("vote stats");
        assertTrue(drain(p).contains("Votes:"));
        assertEquals("1", core.placeholders().resolve(p, "votes_total"));
    }

    @Test
    void aNonAdminCannotSendTestVotes() {
        PlayerMock p = join("Alex");
        p.performCommand("vote test Alex");
        settle();
        assertEquals(0, count(p, Material.DIAMOND));
    }
}
