package dev.nexus.guilds;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.network.NetworkService;
import dev.nexus.network.NetworkSettings;
import dev.nexus.network.NetworkStore;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Two servers = two guild services, two network nodes and one database. */
@Timeout(60)
class NexusGuildsSyncTest {

    private ServerMock server;
    private NexusCore core;
    private NexusGuilds plugin;
    private GuildService one;
    private GuildService two;
    private GuildSync syncOne;
    private GuildSync syncTwo;
    private NetworkService a;
    private NetworkService b;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        core.economy().setProvider(new TestEconomy());
        plugin = MockBukkit.load(NexusGuilds.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        one = plugin.guilds();
        two = new GuildService(plugin, plugin.nexus(), new GuildRepository(core.database()), GuildSettings.from(plugin.settingsFile()), plugin.messages());
        NetworkStore store = new NetworkStore(core.database());
        a = node(store, "alpha");
        b = node(store, "beta");
        syncOne = new GuildSync(plugin, one, a);
        syncTwo = new GuildSync(plugin, two, b);
        syncOne.start();
        syncTwo.start();
    }

    private NetworkService node(NetworkStore store, String id) throws Exception {
        NetworkService n = new NetworkService(plugin, store, new NetworkSettings(id, "g", List.of(), "h", 25565, "secret", 5, 20, 250, 2000, 120, 16384, 60, false, "m"),
                System::currentTimeMillis);
        n.start();
        return n;
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void create(PlayerMock p) throws Exception {
        var f = one.create(p, "Knights", "KN");
        for (int i = 0; i < 100 && !f.isDone(); i++) {
            server.getScheduler().performTicks(1);
            Thread.sleep(20);
        }
        assertEquals(GuildResult.OK, f.getNow(null));
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000));
        server.getScheduler().performTicks(2);
    }

    /** Sends what server one marked dirty, lets server two pick it up and reload. */
    private void propagate() throws Exception {
        settle();
        syncOne.flush();
        long end = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < end) {
            b.poll();
            Thread.sleep(30);
            server.getScheduler().performTicks(2);
        }
    }

    @Test
    void aGuildCreatedOnOneServerAppearsOnTheOther() throws Exception {
        PlayerMock p = server.addPlayer("Anna");
        create(p);
        assertTrue(two.byName("Knights").isEmpty(), "not known before the sync");
        propagate();
        assertTrue(two.byName("Knights").isPresent());
        assertTrue(two.guildOf(p.getUniqueId()).isPresent());
    }

    @Test
    void bankAndMembershipChangesFollow() throws Exception {
        PlayerMock p = server.addPlayer("Anna");
        PlayerMock q = server.addPlayer("Bob");
        create(p);
        propagate();
        one.repository().bankDelta(one.guildOf(p.getUniqueId()).get().id(), 500, 0).get();
        one.invite(p, q);
        one.accept(q, "Knights");
        propagate();
        assertEquals(500.0, two.byName("Knights").get().bank(), 0.01);
        assertTrue(two.guildOf(q.getUniqueId()).isPresent());
    }

    @Test
    void guildChatReachesMembersOnTheOtherServer() throws Exception {
        PlayerMock p = server.addPlayer("Anna");
        create(p);
        propagate();
        while (p.nextComponentMessage() != null) { /* drain */ }
        one.chat(p, "hello knights");
        long end = System.currentTimeMillis() + 5000;
        int lines = 0;
        while (System.currentTimeMillis() < end && lines < 2) {
            server.getScheduler().performTicks(2);
            b.poll();
            Component c;
            while ((c = p.nextComponentMessage()) != null) {
                if (TextFormatter.plain(c).contains("hello knights")) {
                    lines++;
                }
            }
            Thread.sleep(30);
        }
        assertEquals(2, lines, "once locally, once relayed through the other server");
    }

    @Test
    void nothingIsSentWhenNothingChanged() throws Exception {
        long before = new NetworkStore(core.database()).messageCount();
        syncOne.flush();
        assertEquals(before, new NetworkStore(core.database()).messageCount());
    }
}
