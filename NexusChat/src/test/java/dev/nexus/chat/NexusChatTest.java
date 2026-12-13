package dev.nexus.chat;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.friends.FriendService;
import dev.nexus.friends.NexusFriends;
import dev.nexus.moderation.NexusModeration;
import dev.nexus.moderation.PunishmentType;
import dev.nexus.network.NetworkService;
import dev.nexus.network.NetworkSettings;
import dev.nexus.network.NetworkStore;
import dev.nexus.network.NexusNetwork;
import io.papermc.paper.chat.ChatRenderer;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class NexusChatTest {

    private ServerMock server;
    private NexusCore core;
    private NexusFriends friends;
    private NexusChat plugin;
    private ChatService service;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        friends = MockBukkit.load(NexusFriends.class);
        plugin = MockBukkit.load(NexusChat.class);
        service = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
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
        for (int i = 0; i < 12 && !f.isDone(); i++) {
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

    /** What one chat message looks like to everybody: the event after our listener ran. */
    private record Sent(AsyncChatEvent event) {
        Set<PlayerMock> heard(Iterable<PlayerMock> players) {
            Set<PlayerMock> out = new HashSet<>();
            for (PlayerMock p : players) {
                if (event.viewers().contains(p)) {
                    out.add(p);
                }
            }
            return out;
        }

        String line(PlayerMock viewer) {
            return TextFormatter.plain(event.renderer().render(event.getPlayer(), event.getPlayer().displayName(), event.message(), viewer));
        }

        Component component(PlayerMock viewer) {
            return event.renderer().render(event.getPlayer(), event.getPlayer().displayName(), event.message(), viewer);
        }
    }

    private Sent chat(PlayerMock sender, String text) {
        Set<Audience> viewers = new HashSet<>(server.getOnlinePlayers());
        Component msg = Component.text(text);
        AsyncChatEvent e = new AsyncChatEvent(false, sender, viewers, ChatRenderer.defaultRenderer(), msg, msg, null);
        server.getPluginManager().callEvent(e);
        return new Sent(e);
    }

    private static void at(PlayerMock p, double x) {
        p.teleport(new Location(p.getWorld(), x, 64, 0));
    }

    // ------------------------------------------------------------------ channels

    @Test
    void globalChatReachesEveryoneWithTheFormat() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        Sent s = chat(a, "hello there");
        assertEquals(Set.of(a, b), s.heard(List.of(a, b)));
        assertEquals("Alice: hello there", s.line(b));
        assertFalse(s.event().isCancelled());
    }

    @Test
    void localChannelOnlyReachesPlayersInRange() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        at(a, 0);
        at(b, 50);
        at(c, 500);
        assertTrue(service.setActive(a, "local"));
        Sent s = chat(a, "psst");
        assertEquals(Set.of(a, b), s.heard(List.of(a, b, c)));
        assertTrue(s.line(b).startsWith("[local] Alice"));
    }

    @Test
    void channelWithPermissionNeedsIt() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        assertFalse(service.setActive(a, "staff"), "no permission");
        assertEquals("global", service.active(a).id());
        a.addAttachment(plugin, "nexuschat.staff", true);
        b.addAttachment(plugin, "nexuschat.staff", false);
        assertTrue(service.setActive(a, "staff"));
        Sent s = chat(a, "staff only");
        assertEquals(Set.of(a), s.heard(List.of(a, b)), "Bob has no staff permission and does not hear it");
    }

    @Test
    void hidingAChannelSilencesItForThatPlayer() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        assertTrue(service.toggleHidden(b, "global"));
        assertEquals(Set.of(a), chat(a, "hi").heard(List.of(a, b)));
        assertFalse(service.toggleHidden(b, "global"));
        assertEquals(Set.of(a, b), chat(a, "hi again").heard(List.of(a, b)));
    }

    @Test
    void anotherPluginCanRegisterAChannel() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        service.register(new ChatChannel("party", "Party", "<#5CE1A0>[party] <player>: <message>", "", 0, false, false, false,
                p -> List.of(a, b)));
        assertTrue(service.setActive(a, "party"));
        Sent s = chat(a, "our plan");
        assertEquals(Set.of(a, b), s.heard(List.of(a, b, c)));
        assertEquals("[party] Alice: our plan", s.line(b));
        service.unregister("party");
        assertEquals("global", service.active(a).id(), "a channel that is gone falls back");
    }

    // ------------------------------------------------------------------ block list

    @Test
    void blockedSenderIsNotHeardButOthersAre() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        result(friends.service().block(b.getUniqueId(), a.getUniqueId(), "Alice"));
        Sent s = chat(a, "can you hear me");
        assertEquals(Set.of(a, c), s.heard(List.of(a, b, c)));
    }

    @Test
    void blockingWorksOnAnyChannelAndAfterUnblock() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        at(a, 0);
        at(b, 10);
        service.setActive(a, "local");
        result(friends.service().block(b.getUniqueId(), a.getUniqueId(), "Alice"));
        assertEquals(Set.of(a), chat(a, "local one").heard(List.of(a, b)));
        result(friends.service().unblock(b.getUniqueId(), a.getUniqueId()));
        assertEquals(Set.of(a, b), chat(a, "local two").heard(List.of(a, b)));
    }

    @Test
    void whispersRespectBlocksInBothDirections() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        result(friends.service().block(b.getUniqueId(), a.getUniqueId(), "Alice"));
        assertEquals(ChatService.WhisperResult.BLOCKED, service.whisper(a, b, "hi"));
        assertEquals(ChatService.WhisperResult.BLOCKED, service.whisper(b, a, "hi"), "the blocker cannot whisper the blocked either");
        assertEquals("", drain(b));
    }

    // ------------------------------------------------------------------ whispers

    @Test
    void whisperReplyAndSpy() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        c.addAttachment(plugin, "nexuschat.spy", true);
        assertTrue(service.toggleSpy(c));
        assertEquals(ChatService.WhisperResult.OK, service.whisper(a, b, "secret"));
        assertTrue(drain(b).contains("secret") && drain(a).contains("secret"));
        assertEquals(ChatService.WhisperResult.OK, service.whisper(b, a, "reply"));
        assertEquals("Alice", service.replyTarget(b).orElseThrow().getName());
        String spy = drain(c);
        assertTrue(spy.contains("secret") && spy.contains("reply"), spy);
        assertFalse(service.toggleSpy(c));
        service.whisper(a, b, "unseen");
        assertEquals("", drain(c));
    }

    @Test
    void whisperEdgeCases() {
        PlayerMock a = join("Alice");
        assertEquals(ChatService.WhisperResult.SELF, service.whisper(a, a, "me"));
        assertTrue(service.replyTarget(a).isEmpty());
    }

    @Test
    void whisperCommandsWork() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        a.performCommand("msg Bob good evening");
        assertTrue(drain(b).contains("good evening"));
        b.performCommand("r thanks");
        assertTrue(drain(a).contains("thanks"));
        a.performCommand("msg Nobody hello");
        assertTrue(drain(a).contains("not online"));
    }

    @Test
    void channelCommandSwitchesAndListsAndHides() {
        PlayerMock a = join("Alice");
        a.performCommand("channel local");
        assertEquals("local", service.active(a).id());
        a.performCommand("channel staff");
        assertTrue(drain(a).contains("no channel"));
        assertEquals("local", service.active(a).id());
        a.performCommand("channel list");
        String list = drain(a);
        assertTrue(list.contains("global") && list.contains("local") && !list.contains("staff"), list);
        a.performCommand("channel mute global");
        assertTrue(service.isHidden(a, "global"));
    }

    @Test
    void ignoreCommandUsesTheSharedBlockList() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        a.performCommand("ignore Bob");
        for (int i = 0; i < 12 && !friends.service().blocked(a.getUniqueId(), b.getUniqueId()); i++) {
            settle();
        }
        assertTrue(friends.service().blocked(a.getUniqueId(), b.getUniqueId()));
        assertEquals(Set.of(b), chat(b, "hello?").heard(List.of(a, b)), "Alice ignores Bob");
    }

    // ------------------------------------------------------------------ filter and format

    @Test
    void filterCensorsBlocksAndTellsThePlayer() {
        plugin.settingsFile().set("filter.banned-words", List.of("badword"));
        service.update(ChatSettings.from(plugin.settingsFile()));
        PlayerMock a = join("Alice");
        Sent s = chat(a, "this is a badword ok");
        assertEquals("Alice: this is a ******* ok", s.line(a));
        assertTrue(drain(a).contains("changed"));
        plugin.settingsFile().set("filter.block-message", true);
        service.update(ChatSettings.from(plugin.settingsFile()));
        Sent blocked = chat(a, "another badword");
        assertTrue(blocked.event().isCancelled());
        assertTrue(drain(a).contains("friendly"));
    }

    @Test
    void filterStopsRepeatsLinksAndShouting() {
        PlayerMock a = join("Alice");
        assertFalse(chat(a, "same thing").event().isCancelled());
        assertTrue(chat(a, "Same Thing").event().isCancelled(), "repeat");
        assertTrue(chat(a, "go to www.evil.com now").event().isCancelled(), "link");
        Sent caps = chat(a, "STOP SHOUTING AT ME NOW");
        assertEquals("Alice: stop shouting at me now", caps.line(a));
    }

    @Test
    void bypassPermissionSkipsTheFilterAndLinkPermissionAllowsLinks() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        a.addAttachment(plugin, "nexuschat.links", true);
        assertFalse(chat(a, "see www.example.com").event().isCancelled());
        b.addAttachment(plugin, "nexuschat.bypass", true);
        assertFalse(chat(b, "x").event().isCancelled());
        assertFalse(chat(b, "x").event().isCancelled(), "no repeat check for bypass");
    }

    @Test
    void colourCodesNeedPermissionAndMentionsAreMarked() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        Component plain = chat(a, "&cred hi @Bob").component(b);
        assertEquals("Alice: &cred hi @Bob", TextFormatter.plain(plain), "no permission: & stays text");
        a.addAttachment(plugin, "nexuschat.color", true);
        String coloured = chat(a, "&cred").line(b);
        assertEquals("Alice: red", coloured);
        assertEquals(List.of(b), service.mentioned("hey @Bob and @Nobody", List.of(a, b)));
    }

    @Test
    void messageTextCannotInjectMiniMessage() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        String line = chat(a, "<red>boo</red> <click:run_command:/op Alice>x</click>").line(b);
        assertEquals("Alice: <red>boo</red> <click:run_command:/op Alice>x</click>", line);
    }

    // ------------------------------------------------------------------ Bedrock

    private static void markBedrock(NexusCore core, PlayerMock p) throws Exception {
        var profile = core.players().get(p).orElseThrow();
        var f = profile.getClass().getDeclaredField("bedrock");
        f.setAccessible(true);
        f.set(profile, true);
    }

    @Test
    void bedrockViewersGetPlainLegacyColours() throws Exception {
        PlayerMock a = join("Alice");
        PlayerMock java = join("Bob");
        PlayerMock bedrock = join("Carol");
        markBedrock(core, bedrock);
        assertTrue(service.isBedrock(bedrock));
        assertFalse(service.isBedrock(java));
        at(a, 0);
        at(java, 5);
        at(bedrock, 5);
        service.setActive(a, "local");
        Sent s = chat(a, "hello");
        Component forJava = s.component(java);
        Component forBedrock = s.component(bedrock);
        assertEquals("[local] Alice: hello", TextFormatter.plain(forBedrock), "same text");
        assertTrue(hasHex(forJava), "the Java line keeps hex colours");
        assertFalse(hasHex(forBedrock), "the Bedrock line only has the 16 legacy colours");
    }

    private static boolean hasHex(Component c) {
        var color = c.color();
        if (color instanceof net.kyori.adventure.text.format.NamedTextColor == false && color != null) {
            return true;
        }
        for (Component child : c.children()) {
            if (hasHex(child)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ Moderation

    @Test
    void mutedPlayersStaySilentWhenModerationIsInstalled() {
        NexusModeration moderation = MockBukkit.load(NexusModeration.class);
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        result(moderation.service().issue(PunishmentType.MUTE, a.getUniqueId(), "Alice", server.getConsoleSender(), "test", 60_000));
        Sent s = chat(a, "muted me");
        assertTrue(s.event().isCancelled(), "Moderation cancels first, Chat leaves it alone");
        assertFalse(chat(b, "free").event().isCancelled(), "others can still talk");
    }

    /** The network plugin refuses to start without a strong secret, so the test server's config carries one. */
    private NexusNetwork loadNetwork() throws Exception {
        java.io.File dir = new java.io.File(core.getDataFolder().getParentFile(), core.getDataFolder().getName().replace("NexusCore", "NexusNetwork"));
        dir.mkdirs();
        java.nio.file.Files.writeString(new java.io.File(dir, "config.yml").toPath(),
                "security:\n  secret: \"q7Vn2xLk9Pw4Zd8Rf3Ty6Hb1Jm5Cs0Ua\"\n");
        return MockBukkit.load(NexusNetwork.class);
    }

    // ------------------------------------------------------------------ network relay

    @Test
    void networkChannelsReachOtherServersAndRespectBlocks() throws Exception {
        NexusNetwork netPlugin = loadNetwork();
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        NetworkStore store = new NetworkStore(core.database());
        NetworkSettings s = new NetworkSettings("remote", "g", List.of(), "remote.example", 25565, "k", 5, 20, 250, 2000, 120, 16384, 60, false, "maint");
        NetworkService remote = new NetworkService(plugin, store, s, System::currentTimeMillis);
        remote.start();
        ChatRelay relay = new ChatRelay(plugin, service, remote);
        relay.deliver("global", java.util.UUID.randomUUID().toString(), "Zed", "greetings from far away");
        assertTrue(drain(a).contains("Zed: greetings from far away"));
        java.util.UUID zed = java.util.UUID.randomUUID();
        result(friends.service().block(b.getUniqueId(), zed, "Zed"));
        relay.deliver("global", zed.toString(), "Zed", "blocked hello");
        assertFalse(drain(b).contains("blocked hello"));
        assertTrue(drain(a).contains("blocked hello"));
        relay.deliver("local", zed.toString(), "Zed", "local is not shared");
        assertEquals("", drain(a), "only channels with network: true cross servers");
        remote.stop();
        assertNotNull(netPlugin);
    }

    @Test
    void relaySendsAndTheOtherNodeShowsIt() throws Exception {
        loadNetwork();
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        NetworkStore store = new NetworkStore(core.database());
        NetworkService mine = server.getServicesManager().load(NetworkService.class);
        NetworkSettings s = new NetworkSettings("remote", "g", List.of(), "remote.example", 25565, mine.settings().secret(), 5, 20, 250, 2000, 120, 16384, 60, false, "maint");
        NetworkService remote = new NetworkService(plugin, store, s, System::currentTimeMillis);
        remote.start();
        java.util.List<String> got = new java.util.ArrayList<>();
        remote.subscribe("chat.channel", false, (dev.nexus.network.Message m) -> got.add(m.payload()));
        ChatRelay relay = new ChatRelay(plugin, service, mine);
        relay.send(service.channel("global").orElseThrow(), a, "to the other server");
        server.getScheduler().performTicks(3);
        for (int i = 0; i < 100 && got.isEmpty(); i++) {
            Thread.sleep(50);
            server.getScheduler().performTicks(2);
            remote.poll();
        }
        remote.stop();
        assertEquals(1, got.size(), "the other server received it");
        assertTrue(got.get(0).startsWith("global\u0001" + a.getUniqueId() + "\u0001Alice\u0001to the other"), got.get(0));
        assertNotNull(b);
    }

    // ------------------------------------------------------------------ menu and cleanup

    @Test
    void channelMenuListsOnlyUsableChannelsAndSwitches() {
        PlayerMock a = join("Alice");
        new dev.nexus.chat.menu.ChannelsMenu(plugin).open(a);
        settle();
        var inv = a.getOpenInventory().getTopInventory();
        int channels = 0;
        for (var item : inv.getContents()) {
            if (item != null && (item.getType() == org.bukkit.Material.PAPER || item.getType() == org.bukkit.Material.WRITABLE_BOOK)) {
                channels++;
            }
        }
        assertEquals(2, channels, "global and local; staff needs a permission");
    }

    @Test
    void stateIsForgottenOnQuit() {
        PlayerMock a = join("Alice");
        service.setActive(a, "local");
        service.toggleHidden(a, "global");
        a.disconnect();
        assertEquals("global", service.active(a).id());
        assertFalse(service.isHidden(a, "global"));
    }

    @Test
    void capabilityAndServiceAreProvided() {
        assertTrue(core.capabilities().has("social.chat"));
        assertNotNull(server.getServicesManager().load(ChatService.class));
        assertTrue(friends.service() instanceof FriendService);
    }
}
