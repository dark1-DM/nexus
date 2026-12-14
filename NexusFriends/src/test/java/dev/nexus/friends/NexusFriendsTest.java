package dev.nexus.friends;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.social.BlockList;
import dev.nexus.friends.menu.FriendsMenu;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

@Timeout(90)
class NexusFriendsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusFriends plugin;
    private FriendService service;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusFriends.class);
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

    private void befriend(PlayerMock a, PlayerMock b) {
        assertEquals(FriendService.Result.OK, result(service.request(a, b.getUniqueId(), b.getName())));
        assertEquals(FriendService.Result.ACCEPTED, result(service.accept(b, a.getUniqueId(), a.getName())));
    }

    // ------------------------------------------------------------------ requests

    @Test
    void requestAcceptMakesBothFriends() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        assertEquals(FriendService.Result.OK, result(service.request(a, b.getUniqueId(), "Bob")));
        assertTrue(drain(b).contains("wants to be your friend"));
        assertFalse(service.areFriends(a.getUniqueId(), b.getUniqueId()));
        assertEquals(FriendService.Result.ACCEPTED, result(service.accept(b, a.getUniqueId(), "Alice")));
        assertTrue(service.areFriends(a.getUniqueId(), b.getUniqueId()));
        assertTrue(service.areFriends(b.getUniqueId(), a.getUniqueId()));
        assertTrue(drain(a).contains("accepted your request"));
        assertEquals(1, result(service.store().friends(a.getUniqueId())).size());
        assertFalse(result(service.store().hasRequest(a.getUniqueId(), b.getUniqueId())), "request is gone");
    }

    @Test
    void askingSomeoneWhoAskedYouAcceptsAtOnce() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        result(service.request(a, b.getUniqueId(), "Bob"));
        assertEquals(FriendService.Result.ACCEPTED, result(service.request(b, a.getUniqueId(), "Alice")));
        assertTrue(service.areFriends(a.getUniqueId(), b.getUniqueId()));
    }

    @Test
    void denyAndDuplicateAndSelfAndAlreadyFriends() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        assertEquals(FriendService.Result.SELF, result(service.request(a, a.getUniqueId(), "Alice")));
        result(service.request(a, b.getUniqueId(), "Bob"));
        assertEquals(FriendService.Result.ALREADY_REQUESTED, result(service.request(a, b.getUniqueId(), "Bob")));
        assertTrue(result(service.deny(b.getUniqueId(), a.getUniqueId())));
        assertFalse(result(service.deny(b.getUniqueId(), a.getUniqueId())), "nothing left to deny");
        assertEquals(FriendService.Result.NOT_FOUND, result(service.accept(b, a.getUniqueId(), "Alice")));
        befriend(a, b);
        assertEquals(FriendService.Result.ALREADY_FRIENDS, result(service.request(a, b.getUniqueId(), "Bob")));
    }

    @Test
    void removeEndsTheFriendshipForBoth() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        befriend(a, b);
        result(service.remove(a.getUniqueId(), b.getUniqueId()));
        assertFalse(service.areFriends(a.getUniqueId(), b.getUniqueId()));
        assertFalse(service.areFriends(b.getUniqueId(), a.getUniqueId()));
        assertTrue(result(service.store().friends(b.getUniqueId())).isEmpty());
    }

    @Test
    void limitsAreEnforced() {
        plugin.settingsFile().set("max-friends", 1);
        plugin.settingsFile().set("max-pending-requests", 1);
        plugin.settingsFile().save();
        plugin.reload();
        service = plugin.service();
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        PlayerMock d = join("Dave");
        befriend(a, b);
        assertEquals(FriendService.Result.LIMIT_YOU, result(service.request(a, c.getUniqueId(), "Carol")));
        assertEquals(FriendService.Result.OK, result(service.request(c, d.getUniqueId(), "Dave")));
        PlayerMock e = join("Eve");
        assertEquals(FriendService.Result.TOO_MANY_PENDING, result(service.request(e, d.getUniqueId(), "Dave")));
    }

    @Test
    void requestsCanBeSwitchedOff() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        service.setRequestsOff(b.getUniqueId(), true);
        assertEquals(FriendService.Result.REQUESTS_OFF, result(service.request(a, b.getUniqueId(), "Bob")));
        service.setRequestsOff(b.getUniqueId(), false);
        assertEquals(FriendService.Result.OK, result(service.request(a, b.getUniqueId(), "Bob")));
    }

    @Test
    void oldRequestsExpire() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        result(service.store().addRequest(a.getUniqueId(), "Alice", b.getUniqueId(), System.currentTimeMillis() - 30 * 86_400_000L));
        assertTrue(result(service.store().requestsTo(b.getUniqueId(), System.currentTimeMillis() - 7 * 86_400_000L)).isEmpty(), "not listed");
        assertEquals(1, result(service.store().purgeRequests(System.currentTimeMillis() - 7 * 86_400_000L)));
    }

    // ------------------------------------------------------------------ blocks

    @Test
    void blockingRemovesFriendshipAndStopsRequests() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        befriend(a, b);
        result(service.block(a.getUniqueId(), b.getUniqueId(), "Bob"));
        assertTrue(service.blocked(a.getUniqueId(), b.getUniqueId()));
        assertFalse(service.blocked(b.getUniqueId(), a.getUniqueId()), "one direction only");
        assertFalse(service.areFriends(a.getUniqueId(), b.getUniqueId()));
        assertFalse(service.areFriends(b.getUniqueId(), a.getUniqueId()));
        assertEquals(FriendService.Result.BLOCKED, result(service.request(b, a.getUniqueId(), "Alice")), "blocked player cannot ask");
        assertEquals(FriendService.Result.YOU_BLOCKED, result(service.request(a, b.getUniqueId(), "Bob")), "and you must unblock first");
        result(service.unblock(a.getUniqueId(), b.getUniqueId()));
        assertFalse(service.blocked(a.getUniqueId(), b.getUniqueId()));
        assertEquals(FriendService.Result.OK, result(service.request(b, a.getUniqueId(), "Alice")));
    }

    @Test
    void blockingCancelsOpenRequests() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        result(service.request(b, a.getUniqueId(), "Alice"));
        result(service.block(a.getUniqueId(), b.getUniqueId(), "Bob"));
        assertFalse(result(service.store().hasRequest(b.getUniqueId(), a.getUniqueId())));
    }

    @Test
    void blockListIsAvailableToOtherPlugins() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        BlockList list = server.getServicesManager().load(BlockList.class);
        assertNotNull(list);
        result(list.block(a.getUniqueId(), b.getUniqueId(), "Bob"));
        assertTrue(list.blocked(a.getUniqueId(), b.getUniqueId()));
        assertTrue(result(list.blockedAsync(a.getUniqueId(), b.getUniqueId())));
        assertFalse(result(list.blockedAsync(b.getUniqueId(), a.getUniqueId())));
        assertTrue(core.capabilities().has("social.blocklist"));
    }

    @Test
    void blocksOfOfflinePlayersAreReadFromTheDatabase() {
        PlayerMock a = join("Alice");
        UUID bob = UUID.randomUUID();
        result(service.block(a.getUniqueId(), bob, "Bob"));
        UUID aliceId = a.getUniqueId();
        a.disconnect();
        settle();
        assertFalse(service.blocked(aliceId, bob), "cache is dropped on quit");
        assertTrue(result(service.blockedAsync(aliceId, bob)), "but the database still knows");
    }

    @Test
    void blocksSurviveRelogin() {
        PlayerMock a = join("Alice");
        UUID bob = UUID.randomUUID();
        result(service.block(a.getUniqueId(), bob, "Bob"));
        UUID id = a.getUniqueId();
        a.disconnect();
        settle();
        server.addPlayer(new PlayerMock(server, "Alice", id));
        settle();
        settle();
        assertTrue(service.blocked(id, bob));
    }

    // ------------------------------------------------------------------ join messages and menus

    @Test
    void friendsSeeJoinsAndLeaves() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        befriend(a, b);
        drain(a);
        UUID bobId = b.getUniqueId();
        b.disconnect();
        settle();
        assertTrue(drain(a).contains("Bob left"));
        server.addPlayer(new PlayerMock(server, "Bob", bobId));
        for (int i = 0; i < 5; i++) {
            settle();
        }
        assertTrue(drain(a).contains("Bob joined"));
    }

    @Test
    void pendingRequestsAreMentionedAtLogin() {
        PlayerMock a = join("Alice");
        UUID bobId = UUID.randomUUID();
        result(service.store().addRequest(bobId, "Bob", a.getUniqueId(), System.currentTimeMillis()));
        UUID id = a.getUniqueId();
        a.disconnect();
        settle();
        PlayerMock back = new PlayerMock(server, "Alice", id);
        server.addPlayer(back);
        for (int i = 0; i < 6; i++) {
            settle();
        }
        assertTrue(drain(back).contains("1 friend request"));
    }

    @Test
    void menusListFriendsAndAcceptRequests() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        PlayerMock c = join("Carol");
        befriend(a, b);
        result(service.request(c, a.getUniqueId(), "Carol"));
        server.dispatchCommand(a, "friends");
        FriendsMenu menu = null;
        for (int i = 0; i < 10 && (menu == null || !menu.loaded()); i++) {
            settle();
            menu = a.getOpenInventory().getTopInventory().getHolder(false) instanceof FriendsMenu m ? m : null;
        }
        assertNotNull(menu);
        assertTrue(slotNamed(a, "Bob") >= 0, "friend listed");
        server.dispatchCommand(a, "friends requests");
        for (int i = 0; i < 10 && slotNamed(a, "Carol") < 0; i++) {
            settle();
        }
        int slot = slotNamed(a, "Carol");
        assertTrue(slot >= 0);
        a.simulateInventoryClick(a.getOpenInventory(), org.bukkit.event.inventory.ClickType.LEFT, slot);
        for (int i = 0; i < 6; i++) {
            settle();
        }
        assertTrue(service.areFriends(a.getUniqueId(), c.getUniqueId()), "clicking accepts");
    }

    /** Long async chains hop between threads; wait for the visible effect. */
    private void until(java.util.function.BooleanSupplier done) {
        for (int i = 0; i < 100 && !done.getAsBoolean(); i++) {
            server.getScheduler().performTicks(2);
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static int slotNamed(PlayerMock p, String text) {
        var inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            var it = inv.getItem(i);
            if (it != null && it.getItemMeta() != null && it.getItemMeta().displayName() != null
                    && TextFormatter.plain(it.getItemMeta().displayName()).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    @Test
    void commandsWork() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        server.dispatchCommand(a, "friends add Bob");
        settle();
        settle();
        StringBuilder sb = new StringBuilder(drain(a));
        for (int i = 0; i < 100 && !sb.toString().contains("request sent"); i++) {
            // the answer comes after a database round trip; wait for it instead of hoping two settles were enough
            server.getScheduler().performTicks(2);
            try {
                Thread.sleep(25);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            sb.append(drain(a));
        }
        String said = sb.toString();
        assertTrue(said.contains("request sent"), said);
        server.dispatchCommand(b, "friends accept Alice");
        settle();
        settle();
        until(() -> service.areFriends(a.getUniqueId(), b.getUniqueId()));
        assertTrue(service.areFriends(a.getUniqueId(), b.getUniqueId()));
        server.dispatchCommand(a, "friends block Bob");
        until(() -> service.blocked(a.getUniqueId(), b.getUniqueId()));
        assertTrue(service.blocked(a.getUniqueId(), b.getUniqueId()));
        assertFalse(service.areFriends(a.getUniqueId(), b.getUniqueId()));
        server.dispatchCommand(a, "friends block Alice");
        settle();
        assertTrue(drain(a).contains("That is you"));
        assertFalse(service.blocked(a.getUniqueId(), a.getUniqueId()));
    }
}
