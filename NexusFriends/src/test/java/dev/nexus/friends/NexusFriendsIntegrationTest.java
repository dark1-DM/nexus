package dev.nexus.friends;

import dev.nexus.core.NexusCore;
import dev.nexus.mail.MailResult;
import dev.nexus.mail.NexusMail;
import dev.nexus.trade.NexusTrade;
import dev.nexus.trade.TradeResult;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/** Mail and Trade honour the network block list, and the old mail block list moves over. */
@Timeout(90)
class NexusFriendsIntegrationTest {

    private ServerMock server;
    private NexusCore core;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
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
        return p;
    }

    private void mailConfig(NexusMail mail) {
        mail.settingsFile().set("mail.send-cooldown-seconds", 0);
        mail.settingsFile().save();
        mail.reload();
    }

    @Test
    void mailIsRefusedWhenTheRecipientBlockedTheSenderInFriends() {
        NexusMail mail = MockBukkit.load(NexusMail.class);
        mailConfig(mail);
        NexusFriends friends = MockBukkit.load(NexusFriends.class);
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        assertEquals(MailResult.OK, result(mail.mail().send(alice, bob.getUniqueId(), "Bob", "hello", 0, Map.of())));
        result(friends.service().block(bob.getUniqueId(), alice.getUniqueId(), "Alice"));
        assertEquals(MailResult.RECIPIENT_BLOCKS_YOU, result(mail.mail().send(alice, bob.getUniqueId(), "Bob", "again", 0, Map.of())));
        // blocking an offline player works through the same list
        UUID bobId = bob.getUniqueId();
        bob.disconnect();
        settle();
        assertEquals(MailResult.RECIPIENT_BLOCKS_YOU, result(mail.mail().send(alice, bobId, "Bob", "offline", 0, Map.of())));
    }

    @Test
    void mailBlockCommandsAlsoBlockEverywhereElse() {
        NexusMail mail = MockBukkit.load(NexusMail.class);
        NexusFriends friends = MockBukkit.load(NexusFriends.class);
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        result(mail.mail().block(bob.getUniqueId(), alice.getUniqueId(), "Alice"));
        assertTrue(friends.service().blocked(bob.getUniqueId(), alice.getUniqueId()), "a mail block is a network block");
        result(mail.mail().unblock(bob.getUniqueId(), alice.getUniqueId()));
        assertFalse(friends.service().blocked(bob.getUniqueId(), alice.getUniqueId()));
    }

    @Test
    void theOldMailBlockListMovesOverOnce() {
        NexusMail mail = MockBukkit.load(NexusMail.class);
        PlayerMock alice = join("Alice");
        UUID bob = UUID.randomUUID();
        result(mail.mail().block(alice.getUniqueId(), bob, "Bob"));   // Friends is not running yet: only the mail table has it
        NexusFriends friends = MockBukkit.load(NexusFriends.class);
        settle();
        UUID id = alice.getUniqueId();
        assertTrue(result(friends.service().blockedAsync(id, bob)), "moved by migration 2");
        result(friends.service().unblock(id, bob));
        assertFalse(result(friends.service().blockedAsync(id, bob)), "unblocked in Friends");
    }

    @Test
    void tradeRequestsRespectTheBlockList() {
        NexusTrade trade = MockBukkit.load(NexusTrade.class);
        NexusFriends friends = MockBukkit.load(NexusFriends.class);
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        result(friends.service().block(bob.getUniqueId(), alice.getUniqueId(), "Alice"));
        assertEquals(TradeResult.TARGET_OFF, trade.trade().request(alice, bob), "blocked: refused without saying why");
        assertEquals(TradeResult.TARGET_OFF, trade.trade().request(bob, alice), "and the blocker cannot start one either");
        result(friends.service().unblock(bob.getUniqueId(), alice.getUniqueId()));
        assertEquals(TradeResult.OK, trade.trade().request(alice, bob));
    }
}
