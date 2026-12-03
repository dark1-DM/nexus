package dev.nexus.discord;

import com.google.gson.JsonObject;
import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.discord.hook.AuctionHook;
import dev.nexus.discord.hook.CrateHook;
import dev.nexus.discord.hook.QuestHook;
import dev.nexus.discord.transport.WebhookTransport;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.logging.Handler;
import java.util.logging.LogRecord;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusDiscordTest {

    private ServerMock server;
    private NexusCore core;
    private NexusDiscord plugin;
    private FakeDiscord discord;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusDiscord.class);
        discord = new FakeDiscord();
        configure(Map.of("transport.allow-local-webhooks", true,
                "channels.events.webhook", discord.url("events"),
                "channels.chat.webhook", discord.url("chat"),
                "channels.staff.webhook", discord.url("staff"),
                "channels.announcements.webhook", discord.url("announce"),
                "channels.status.webhook", discord.url("status")));
        server.getScheduler().performTicks(2); // runs the server-start task
        Thread.sleep(300);
        discord.requests.clear();
    }

    @AfterEach
    void tearDown() {
        DiscordService.environment = System::getenv;
        MockBukkit.unmock();
        discord.close();
    }

    private void configure(Map<String, Object> values) {
        values.forEach((k, v) -> plugin.settingsFile().set(k, v));
        plugin.settingsFile().save();
        plugin.reload();
    }

    private void settle() throws Exception {
        for (int i = 0; i < 4; i++) {
            org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(1);
        }
    }

    private static String drain(PlayerMock player) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = player.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private static JsonObject embed(FakeDiscord.Request r) {
        return r.body().getAsJsonArray("embeds").get(0).getAsJsonObject();
    }

    @Test
    void serverStartAndJoinGoToTheEventsWebhookWithMentionsOff() throws Exception {
        // the start message from setUp was sent; a join (first join) follows
        PlayerMock steve = server.addPlayer("Steve");
        settle();
        assertTrue(discord.awaitTo("events", 1));
        FakeDiscord.Request r = discord.to("events").get(0);
        assertEquals("POST", r.method());
        assertEquals("wait=true", r.query());
        JsonObject e = embed(r);
        String author = e.getAsJsonObject("author").get("name").getAsString();
        assertTrue(author.contains("Steve"), author);
        assertTrue(e.getAsJsonObject("author").get("icon_url").getAsString()
                .contains(steve.getUniqueId().toString().replace("-", "")));
        assertEquals(0, r.body().getAsJsonObject("allowed_mentions").getAsJsonArray("parse").size());
        assertEquals(0xFFB86B, e.get("color").getAsInt(), "first join uses the first-join format");
        steve.disconnect();
        settle();
        assertTrue(discord.awaitTo("events", 2));
        String left = embed(discord.to("events").get(1)).getAsJsonObject("author").get("name").getAsString();
        assertEquals("Steve left the server", left);
    }

    @Test
    void chatIsEscapedAndSentAsThePlayer() throws Exception {
        PlayerMock p = server.addPlayer("Alex");
        settle();
        discord.await(1);
        discord.requests.clear();
        AsyncChatEvent chat = new AsyncChatEvent(true, p, new HashSet<>(),
                (source, name, message, viewer) -> message, Component.text("@everyone look at **this** _now_"),
                Component.text("@everyone look at **this** _now_"), null);
        Thread async = new Thread(() -> server.getPluginManager().callEvent(chat));
        async.start();
        async.join();
        assertTrue(discord.awaitTo("chat", 1));
        FakeDiscord.Request r = discord.to("chat").get(0);
        String content = r.body().get("content").getAsString();
        assertFalse(content.contains("@everyone"), content);
        assertTrue(content.contains("\\*\\*this\\*\\*"), content);
        assertTrue(content.contains("\\_now\\_"), content);
        assertEquals("Alex", r.body().get("username").getAsString());
        assertTrue(r.body().get("avatar_url").getAsString().startsWith("https://mc-heads.net/avatar/"));
    }

    @Test
    void autoEventsAreOffWhenDiscordSrvPostsThem() {
        DiscordService d = plugin.discord();
        assertTrue(d.enabled("join"));
        assertTrue(d.enabled("chat"));
        d.setDiscordSrv(new FakeTransport("discordsrv"));
        assertFalse(d.enabled("join"), "DiscordSRV posts joins itself");
        assertFalse(d.enabled("chat"));
        assertTrue(d.enabled("first-join"));
        configure(Map.of("events.join.enabled", true));
        assertTrue(d.enabled("join"), "true forces it on");
        configure(Map.of("transport.mode", "webhook"));
        assertTrue(d.enabled("chat"), "auto is on again when DiscordSRV isn't used");
    }

    @Test
    void autoModeUsesDiscordSrvForChannelsWithATargetAndWebhooksForTheRest() throws Exception {
        DiscordService d = plugin.discord();
        FakeTransport srv = new FakeTransport("discordsrv");
        d.setDiscordSrv(srv);
        configure(Map.of("channels.staff.discordsrv", ""));
        assertEquals("discordsrv", d.transportFor(d.target("events")).name());
        assertEquals("webhook", d.transportFor(d.target("staff")).name());
        d.send("events", plugin.formats().render("test", d.base().put("channel", "events"))).get(5, TimeUnit.SECONDS);
        assertEquals(1, srv.sent.size());
        configure(Map.of("transport.mode", "discordsrv"));
        assertNull(d.transportFor(d.target("staff")), "discordsrv mode never uses webhooks");
        configure(Map.of("transport.mode", "webhook"));
        assertEquals("webhook", d.transportFor(d.target("events")).name());
    }

    @Test
    void rateLimitsAreWaitedOutAndServerErrorsRetried() throws Exception {
        discord.respond(429, "{\"message\":\"You are being rate limited.\",\"retry_after\":0.05,\"global\":false}");
        discord.respond(502, "");
        String id = plugin.discord().send("events", plugin.formats().render("test",
                plugin.discord().base().put("channel", "events"))).get(10, TimeUnit.SECONDS);
        assertNotNull(id);
        assertEquals(3, discord.to("events").size(), "429, 502, then delivered");
        assertEquals(0, plugin.discord().webhook().failedCount());
    }

    @Test
    void failuresAreCountedAndTheWebhookUrlIsNeverLogged() throws Exception {
        List<String> logged = new java.util.concurrent.CopyOnWriteArrayList<>();
        Handler h = new Handler() {
            @Override
            public void publish(LogRecord record) {
                logged.add(record.getMessage());
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        };
        plugin.getLogger().addHandler(h);
        discord.respond(401, "{\"message\":\"Invalid Webhook Token\",\"code\":50027}");
        assertNull(plugin.discord().send("events", plugin.formats().render("test",
                plugin.discord().base().put("channel", "events"))).get(5, TimeUnit.SECONDS));
        assertEquals(1, plugin.discord().failed());
        assertTrue(plugin.discord().lastError().contains("401"));
        assertTrue(plugin.discord().lastError().contains("events"));
        assertFalse(logged.isEmpty());
        for (String line : logged) {
            assertFalse(line.contains("/api/webhooks/"), line);
        }
        assertFalse(plugin.discord().target("events").toString().contains("webhooks"));
        plugin.getLogger().removeHandler(h);
    }

    @Test
    void webhookUrlsMustBeDiscordUrlsAndCanComeFromTheEnvironment() {
        WebhookTransport strict = new WebhookTransport(10, 5, false, m -> { });
        assertTrue(strict.valid("https://discord.com/api/webhooks/123/abc-DEF_1"));
        assertTrue(strict.valid("https://canary.discord.com/api/v10/webhooks/123/abc"));
        assertFalse(strict.valid("https://evil.example/api/webhooks/123/abc"));
        assertFalse(strict.valid("http://discord.com/api/webhooks/123/abc"));
        assertFalse(strict.valid("http://127.0.0.1:8080/api/webhooks/1/x"), "local only when allowed");
        strict.close();
        DiscordService.environment = name -> name.equals("NEXUS_STAFF_HOOK") ? "https://discord.com/api/webhooks/9/secret" : null;
        configure(Map.of("channels.staff.webhook", "env:NEXUS_STAFF_HOOK", "channels.chat.webhook", "env:MISSING"));
        assertEquals("https://discord.com/api/webhooks/9/secret", plugin.discord().target("staff").webhook());
        assertFalse(plugin.discord().target("chat").hasWebhook());
        assertNull(plugin.discord().transportFor(plugin.discord().target("chat")));
    }

    @Test
    void fullQueuesDropTheOldestMessage() throws Exception {
        configure(Map.of("transport.queue-size", 2));
        discord.gate = new CountDownLatch(1);
        DiscordService d = plugin.discord();
        var first = d.send("events", plugin.formats().render("test", d.base().put("channel", "1")));
        Thread.sleep(200); // the first one is being sent (held by the gate)
        var second = d.send("events", plugin.formats().render("test", d.base().put("channel", "2")));
        var third = d.send("events", plugin.formats().render("test", d.base().put("channel", "3")));
        var fourth = d.send("events", plugin.formats().render("test", d.base().put("channel", "4")));
        discord.gate.countDown();
        assertNotNull(first.get(5, TimeUnit.SECONDS));
        assertNull(second.get(5, TimeUnit.SECONDS), "dropped");
        assertNotNull(third.get(5, TimeUnit.SECONDS));
        assertNotNull(fourth.get(5, TimeUnit.SECONDS));
        assertEquals(1, d.dropped());
        assertEquals(3, discord.to("events").size());
    }

    @Test
    void adminActionsGoToTheStaffChannelUnlessIgnored() throws Exception {
        core.audit().record(UUID.randomUUID(), "Mod", "NexusEconomy", "eco.give", "Steve", "1000 <@123> @everyone");
        core.audit().record(UUID.randomUUID(), "Mod", "NexusCosmetics", "cosmetic.buy", "Steve", "fox");
        settle();
        assertTrue(discord.awaitTo("staff", 1));
        Thread.sleep(200);
        List<FakeDiscord.Request> staff = discord.to("staff");
        assertEquals(1, staff.size());
        JsonObject e = embed(staff.get(0));
        assertTrue(e.get("title").getAsString().contains("eco.give"));
        String description = e.get("description").getAsString();
        assertTrue(description.contains("Mod") && description.contains("Steve"), description);
        assertFalse(description.contains("@everyone"), description);
        assertEquals("NexusEconomy", e.getAsJsonObject("footer").get("text").getAsString());
    }

    @Test
    void statusMessageIsEditedInPlaceAndRepostedWhenDeleted() throws Exception {
        configure(Map.of("status.enabled", true));
        StatusUpdater status = plugin.status();
        String id = status.update().get(5, TimeUnit.SECONDS);
        assertNotNull(id);
        assertEquals(id, status.messageId("status", "webhook"));
        String again = status.update().get(5, TimeUnit.SECONDS);
        assertEquals(id, again);
        List<FakeDiscord.Request> reqs = discord.to("status");
        assertEquals("POST", reqs.get(0).method());
        assertEquals("PATCH", reqs.get(1).method());
        assertTrue(reqs.get(1).path().endsWith("/messages/" + id));
        assertFalse(reqs.get(1).body().has("username"), "edits can't change the sender");
        discord.respond(404, "{\"message\":\"Unknown Message\",\"code\":10008}");
        String reposted = status.update().get(5, TimeUnit.SECONDS);
        assertNotNull(reposted);
        assertFalse(reposted.equals(id));
        assertEquals(reposted, status.messageId("status", "webhook"));
        assertTrue(embed(reqs.get(0)).get("description").getAsString().contains("players online"));
    }

    @Test
    void auctionCrateAndQuestAnnouncements() throws Exception {
        PlayerMock p = server.addPlayer("Steve");
        settle();
        discord.await(1);
        discord.requests.clear();
        var pm = server.getPluginManager();
        pm.registerEvents(new AuctionHook(plugin), plugin);
        pm.registerEvents(new CrateHook(plugin), plugin);
        pm.registerEvents(new QuestHook(plugin), plugin);

        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD, 1);
        var cheap = new dev.nexus.auction.Listing("a1", p.getUniqueId(), "Steve", sword, 50, 0, 0,
                dev.nexus.auction.Listing.Status.SOLD, UUID.randomUUID(), "Alex", 0, false, false, 0, 0, null);
        var big = new dev.nexus.auction.Listing("a2", p.getUniqueId(), "Steve", sword, 5000, 0, 0,
                dev.nexus.auction.Listing.Status.SOLD, UUID.randomUUID(), "Alex", 0, false, false, 0, 0, null);
        pm.callEvent(new dev.nexus.auction.event.AuctionSoldEvent(cheap, 50));
        pm.callEvent(new dev.nexus.auction.event.AuctionSoldEvent(big, 5000));
        pm.callEvent(new dev.nexus.auction.event.AuctionListedEvent(big)); // auction-listed is off by default

        var quiet = new dev.nexus.crates.CrateReward("coal", "<gray>Coal", 90, "common", null, false, null);
        var loud = new dev.nexus.crates.CrateReward("elytra", "<gold><bold>Elytra", 10, "legendary", null, true, null);
        var crate = new dev.nexus.crates.Crate("rare", "<#9D7BFF>Rare Crate", null, null, null, null, true, null,
                List.of(), List.of(), List.of(quiet, loud), 0);
        pm.callEvent(new dev.nexus.crates.event.CrateWinEvent(p, crate, quiet, crate.chance(quiet)));
        pm.callEvent(new dev.nexus.crates.event.CrateWinEvent(p, crate, loud, crate.chance(loud)));

        var story = quest("dragon", dev.nexus.quests.QuestCategory.STORY, "<red>Slay the Dragon");
        var daily = quest("miner", dev.nexus.quests.QuestCategory.DAILY, "Miner");
        pm.callEvent(new dev.nexus.quests.event.QuestCompleteEvent(p, daily));
        pm.callEvent(new dev.nexus.quests.event.QuestCompleteEvent(p, story));

        assertTrue(discord.awaitTo("announce", 3));
        Thread.sleep(200);
        List<FakeDiscord.Request> ann = discord.to("announce");
        assertEquals(3, ann.size(), "sale over min-price, broadcast prize, story quest");
        String sale = embed(ann.get(0)).get("description").getAsString();
        assertTrue(sale.contains("Diamond Sword") && sale.contains("5"), sale);
        assertTrue(embed(ann.get(0)).getAsJsonObject("author").get("name").getAsString().contains("Alex bought from Steve"));
        String prize = embed(ann.get(1)).get("description").getAsString();
        assertTrue(prize.contains("Elytra") && prize.contains("10.00%"), prize);
        assertEquals("Steve opened a Rare Crate", embed(ann.get(1)).getAsJsonObject("author").get("name").getAsString());
        assertTrue(embed(ann.get(2)).get("description").getAsString().contains("Slay the Dragon"));
    }

    private static dev.nexus.quests.Quest quest(String id, dev.nexus.quests.QuestCategory type, String name) {
        return new dev.nexus.quests.Quest(id, type, "", name, Material.BOOK, List.of(), List.of(), null, List.of(), 1,
                null, 0, 0, 0, 0, null, List.of(), false, false);
    }

    @Test
    void discordCommandsCheckChannelsRolesAndLinks() throws Exception {
        PlayerMock p = server.addPlayer("Steve");
        settle();
        DiscordCommands cmds = plugin.discordCommands();
        Set<String> chan = Set.of("123", "global");
        assertNull(cmds.check("hello", chan, Set.of()).parsed());
        assertNull(cmds.check("!unknown", chan, Set.of()).parsed());
        DiscordCommands.Check status = cmds.check("!status", chan, Set.of());
        assertNotNull(status.parsed());
        String reply = cmds.reply(status.parsed(), null);
        assertTrue(reply.contains("Nexus SMP") && reply.contains("1/"), reply);
        assertTrue(cmds.reply(cmds.check("!players", chan, Set.of()).parsed(), null).contains("Steve"));

        assertTrue(cmds.reply(cmds.check("!me", chan, Set.of()).parsed(), null).contains("Link your Minecraft account"));
        String me = cmds.reply(cmds.check("!me", chan, Set.of()).parsed(), p.getUniqueId());
        assertTrue(me.contains("**Steve**") && me.contains("playtime"), me);
        String unknown = cmds.reply(cmds.check("!profile Nobody_Here", chan, Set.of()).parsed(), null);
        assertTrue(unknown.contains("No player named"), unknown);
        assertTrue(cmds.reply(cmds.check("!profile @everyone", chan, Set.of()).parsed(), null).contains("@​"));

        configure(Map.of("discord-commands.commands.status.roles", List.of("Staff"),
                "discord-commands.channels", List.of("bot-commands")));
        assertNull(cmds.check("!status", chan, Set.of("Staff")).parsed(), "wrong channel: ignored");
        Set<String> botChannel = Set.of("999", "bot-commands");
        DiscordCommands.Check denied = cmds.check("!status", botChannel, Set.of("Member"));
        assertNull(denied.parsed());
        assertTrue(denied.reply().contains("don't have the role"));
        assertNotNull(cmds.check("!STATUS", botChannel, Set.of("staff")).parsed(), "role names ignore case");
        configure(Map.of("discord-commands.enabled", false));
        assertNull(cmds.check("!players", botChannel, Set.of()).parsed());
    }

    @Test
    void ndiscordCommands() throws Exception {
        PlayerMock admin = server.addPlayer("Admin");
        admin.setOp(true);
        PlayerMock player = server.addPlayer("Player");
        settle();
        drain(admin);
        drain(player);
        discord.requests.clear();

        player.performCommand("ndiscord");
        assertTrue(drain(player).contains("needs DiscordSRV"));
        plugin.setLinks(new AccountLinks() {
            @Override
            public String linkedName(UUID uuid) {
                return uuid.equals(admin.getUniqueId()) ? "admin_dc" : null;
            }

            @Override
            public UUID linkedUuid(String discordId) {
                return null;
            }
        });
        admin.performCommand("ndiscord link");
        player.performCommand("ndiscord link");
        for (int i = 0; i < 5; i++) {
            settle();
            Thread.sleep(100);
        }
        String adminLink = drain(admin);
        assertTrue(adminLink.contains("admin_dc"), adminLink);
        assertTrue(drain(player).contains("not linked"));
        assertEquals("yes", core.placeholders().resolve(admin, "discord_linked"));
        assertEquals("no", core.placeholders().resolve(player, "discord_linked"));

        player.performCommand("ndiscord staff hi");
        assertTrue(drain(player).toLowerCase().contains("permission"));
        admin.performCommand("ndiscord staff Grief at spawn @here");
        assertTrue(drain(admin).contains("Sent to the staff channel"));
        admin.performCommand("ndiscord test announcements");
        assertTrue(drain(admin).contains("queued for announcements via webhook"));
        admin.performCommand("ndiscord test nope");
        assertTrue(drain(admin).contains("Unknown channel"));
        assertTrue(discord.awaitTo("staff", 1));
        assertTrue(discord.awaitTo("announce", 1));
        JsonObject note = embed(discord.to("staff").get(0));
        assertTrue(note.get("description").getAsString().contains("Grief at spawn"));
        assertFalse(note.get("description").getAsString().contains("@here"));
        assertTrue(discord.to("announce").get(0).body().get("content").getAsString().contains("announcements"));

        admin.performCommand("ndiscord status");
        String status = drain(admin);
        assertTrue(status.contains("Transport: webhook"), status);
        assertTrue(status.contains("not installed"), status);
        assertTrue(status.contains("events → webhook"), status);
        assertFalse(status.contains("/api/webhooks/"), "never shows webhook URLs");
        admin.performCommand("ndiscord reload");
        assertTrue(drain(admin).contains("reloaded"));
        assertEquals("webhook", core.placeholders().resolve(admin, "discord_transport"));
    }

    @Test
    void formatsEscapeOnlyWhereDiscordShowsMarkdown() {
        Formats.Values v = new Formats.Values().put("player", "x_Steve_x").raw("server", "**Bold**");
        assertEquals("x\\_Steve\\_x / **Bold**", Formats.fill("{player} / {server}", v, true));
        assertEquals("x_Steve_x / **Bold**", Formats.fill("{player} / {server}", v, false));
        assertEquals("@​everyone", Formats.fill("{p}", new Formats.Values().put("p", "@everyone"), false));
        assertEquals("{missing}", Formats.fill("{missing}", v, true));
        String longText = "a".repeat(5000);
        DiscordMessage m = plugin.formats().render("staff-note", new Formats.Values().put("message", longText)
                .put("player", "Steve").raw("avatar", "not a url"));
        assertEquals(4096, m.embed().description().length());
        assertEquals("", m.embed().authorIcon(), "invalid URLs are left out");
        assertNull(plugin.formats().render("does-not-exist", v));
    }

    /** A transport that records instead of sending. */
    static final class FakeTransport implements dev.nexus.discord.transport.Transport {
        final String name;
        final List<DiscordMessage> sent = new java.util.ArrayList<>();

        FakeTransport(String name) {
            this.name = name;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public boolean ready() {
            return true;
        }

        @Override
        public boolean supports(Target target) {
            return target.hasDiscordSrv();
        }

        @Override
        public java.util.concurrent.CompletableFuture<String> send(Target target, DiscordMessage message) {
            sent.add(message);
            return java.util.concurrent.CompletableFuture.completedFuture("1");
        }

        @Override
        public java.util.concurrent.CompletableFuture<Boolean> edit(Target target, String id, DiscordMessage message) {
            return java.util.concurrent.CompletableFuture.completedFuture(true);
        }
    }
}
