package dev.nexus.notifications;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.notifications.menu.InboxMenu;
import dev.nexus.notifications.menu.SettingsMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class NexusNotificationsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusNotifications plugin;
    private NotificationService service;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusNotifications.class);
        service = plugin.service();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        config("join-delay-ticks", 1);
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
        for (int i = 0; i < 6 && !f.isDone(); i++) {
            settle();
        }
        assertTrue(f.isDone());
        return f.join();
    }

    private void config(String path, Object value) {
        plugin.settingsFile().set(path, value);
        plugin.settingsFile().save();
        plugin.reload();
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

    // ------------------------------------------------------------------ text safety

    @Test
    void valuesAreEscapedSoPlayersCannotInjectFormatting() {
        String evil = "<click:run_command:/op Mallory><red>pwned</red></click>";
        String rendered = NotificationService.render("<gold>Gift from <name></gold>", Map.of("name", evil));
        String plain = TextFormatter.plain(TextFormatter.parse(rendered));
        assertTrue(plain.contains("<click:run_command:/op Mallory>"), "shown as literal text: " + plain);
        assertEquals(0, TextFormatter.parse(rendered).clickEvent() == null ? 0 : 1, "no click event on the whole line");
        assertFalse(containsClick(TextFormatter.parse(rendered)), "no click event anywhere");
    }

    private static boolean containsClick(Component c) {
        if (c.clickEvent() != null) {
            return true;
        }
        return c.children().stream().anyMatch(NexusNotificationsTest::containsClick);
    }

    // ------------------------------------------------------------------ delivery

    @Test
    void onlinePlayersGetItAtOnceAndItLandsInTheInbox() {
        PlayerMock a = join("Alice");
        var outcome = result(service.notify(a.getUniqueId(), "system", "Hello <who>", Map.of("who", "Alice")));
        assertEquals(NotificationService.Outcome.DELIVERED, outcome);
        assertTrue(drain(a).contains("Hello Alice"));
        var inbox = result(service.store().inbox(a.getUniqueId(), 50));
        assertEquals(1, inbox.size());
        assertTrue(inbox.get(0).delivered() && inbox.get(0).unread());
    }

    @Test
    void unknownCategoryIsRejected() {
        PlayerMock a = join("Alice");
        assertEquals(NotificationService.Outcome.UNKNOWN_CATEGORY, result(service.notify(a.getUniqueId(), "nope", "x", Map.of())));
    }

    @Test
    void offlinePlayersGetItOnJoin() {
        PlayerMock tmp = server.addPlayer("Carol");
        UUID offline = tmp.getUniqueId();
        tmp.disconnect();
        settle();
        assertEquals(NotificationService.Outcome.QUEUED, result(service.notify(offline, "system", "While you were away", Map.of())));
        assertEquals(1, result(service.store().pending(offline)).size());
        PlayerMock back = new PlayerMock(server, "Carol", offline);
        server.addPlayer(back);
        settle();
        settle();
        assertTrue(drain(back).contains("While you were away"));
        assertEquals(0, result(service.store().pending(offline)).size(), "nothing left waiting");
    }

    @Test
    void manyWaitingNotificationsBecomeOneSummary() {
        PlayerMock tmp = server.addPlayer("Dave");
        UUID id = tmp.getUniqueId();
        tmp.disconnect();
        settle();
        for (int i = 0; i < 8; i++) {
            result(service.notify(id, "system", "n" + i, Map.of()));
        }
        PlayerMock back = new PlayerMock(server, "Dave", id);
        server.addPlayer(back);
        settle();
        settle();
        String text = drain(back);
        assertTrue(text.contains("8 new notifications"), text);
        assertFalse(text.contains("n3"), "not listed one by one");
    }

    @Test
    void theOfflineQueueIsCapped() {
        config("pending-cap", 10);
        PlayerMock tmp = server.addPlayer("Eve");
        UUID id = tmp.getUniqueId();
        tmp.disconnect();
        settle();
        for (int i = 0; i < 25; i++) {
            result(service.notify(id, "system", "n" + i, Map.of()));
        }
        assertEquals(10, result(service.store().pending(id)).size());
    }

    // ------------------------------------------------------------------ preferences

    @Test
    void switchedOffCategoriesAreSuppressedButSecurityIsForced() {
        PlayerMock a = join("Alice");
        var social = service.category("social").orElseThrow();
        var security = service.category("security").orElseThrow();
        result(service.setEnabled(a.getUniqueId(), social, false));
        result(service.setEnabled(a.getUniqueId(), security, false));
        assertEquals(NotificationService.Outcome.SUPPRESSED, result(service.notify(a.getUniqueId(), "social", "hi", Map.of())));
        assertEquals(NotificationService.Outcome.DELIVERED, result(service.notify(a.getUniqueId(), "security", "new login", Map.of())));
    }

    @Test
    void preferencesSurviveAReconnect() {
        PlayerMock a = join("Alice");
        UUID id = a.getUniqueId();
        result(service.setDnd(id, true));
        result(service.setEnabled(id, service.category("economy").orElseThrow(), false));
        a.disconnect();
        settle();
        PlayerMock back = new PlayerMock(server, "Alice", id);
        server.addPlayer(back);
        settle();
        settle();
        assertTrue(service.dndSwitch(id));
        assertFalse(service.enabled(id, service.category("economy").orElseThrow()));
    }

    @Test
    void doNotDisturbHoldsBackEverythingExceptHighPriority() {
        PlayerMock a = join("Alice");
        result(service.setDnd(a.getUniqueId(), true));
        assertEquals(NotificationService.Outcome.QUEUED, result(service.notify(a.getUniqueId(), "system", "later", Map.of())));
        assertEquals(NotificationService.Outcome.DELIVERED, result(service.notify(a.getUniqueId(), "security", "urgent", Map.of())));
        String text = drain(a);
        assertTrue(text.contains("urgent") && !text.contains("later"));
        result(service.setDnd(a.getUniqueId(), false));
        assertEquals(1, result(service.deliverPending(a.getUniqueId())));
        settle();
        assertTrue(drain(a).contains("later"));
    }

    @Test
    void staffCategoriesOnlyReachStaff() {
        PlayerMock player = join("Alice");
        PlayerMock staff = join("Staffy");
        staff.addAttachment(plugin, "nexusnotifications.staff", true);
        player.addAttachment(plugin, "nexusnotifications.staff", false);
        assertEquals(NotificationService.Outcome.SUPPRESSED, result(service.notify(player.getUniqueId(), "staff", "alert", Map.of())));
        assertEquals(NotificationService.Outcome.DELIVERED, result(service.notify(staff.getUniqueId(), "staff", "alert", Map.of())));
    }

    // ------------------------------------------------------------------ spam control

    @Test
    void rateLimitSendsTheOverflowToTheInboxOnly() {
        config("rate-limit.max-per-minute", 3);
        PlayerMock a = join("Alice");
        int delivered = 0;
        int inboxOnly = 0;
        for (int i = 0; i < 6; i++) {
            var o = result(service.notify(a.getUniqueId(), "system", "msg" + i, Map.of()));
            if (o == NotificationService.Outcome.DELIVERED) {
                delivered++;
            } else if (o == NotificationService.Outcome.INBOX_ONLY) {
                inboxOnly++;
            }
        }
        assertEquals(3, delivered);
        assertEquals(3, inboxOnly);
        assertEquals(NotificationService.Outcome.DELIVERED, result(service.notify(a.getUniqueId(), "security", "urgent", Map.of())),
                "high priority ignores the limit");
        assertEquals(7, result(service.store().inbox(a.getUniqueId(), 50)).size(), "everything is in the inbox");
    }

    @Test
    void theSameTextAgainIsCountedNotShownAgain() {
        PlayerMock a = join("Alice");
        assertEquals(NotificationService.Outcome.DELIVERED, result(service.notify(a.getUniqueId(), "system", "same", Map.of())));
        drain(a);
        assertEquals(NotificationService.Outcome.INBOX_ONLY, result(service.notify(a.getUniqueId(), "system", "same", Map.of())));
        assertEquals(NotificationService.Outcome.INBOX_ONLY, result(service.notify(a.getUniqueId(), "system", "same", Map.of())));
        settle();
        assertEquals("", drain(a));
        var inbox = result(service.store().inbox(a.getUniqueId(), 50));
        assertEquals(1, inbox.size());
        assertEquals(3, inbox.get(0).count());
    }

    // ------------------------------------------------------------------ menus and commands

    @Test
    void inboxMenuListsMarksReadAndDeletes() {
        PlayerMock a = join("Alice");
        result(service.notify(a.getUniqueId(), "system", "first thing", Map.of()));
        a.performCommand("notifications");
        settle();
        settle();
        assertInstanceOf(InboxMenu.class, a.getOpenInventory().getTopInventory().getHolder());
        int slot = slotNamed(a, "NEW");
        assertTrue(slot >= 0, "unread entry shown");
        a.simulateInventoryClick(a.getOpenInventory(), ClickType.LEFT, slot);
        settle();
        settle();
        assertTrue(result(service.store().inbox(a.getUniqueId(), 50)).get(0).readAt() > 0, "marked read");
        slot = slotNamed(a, "Server news");
        assertTrue(slot >= 0, "now shown as read");
        a.simulateInventoryClick(a.getOpenInventory(), ClickType.RIGHT, slot);
        settle();
        settle();
        assertEquals(0, result(service.store().inbox(a.getUniqueId(), 50)).size(), "deleted");
    }

    @Test
    void settingsMenuSwitchesCategoriesAndDnd() {
        PlayerMock a = join("Alice");
        a.performCommand("notifications settings");
        settle();
        assertInstanceOf(SettingsMenu.class, a.getOpenInventory().getTopInventory().getHolder());
        int slot = slotNamed(a, "Friends, party and guild");
        assertTrue(slot >= 0);
        a.simulateInventoryClick(a.getOpenInventory(), ClickType.LEFT, slot);
        settle();
        assertFalse(service.enabled(a.getUniqueId(), service.category("social").orElseThrow()));
        assertTrue(slotNamed(a, "Staff alerts") < 0, "players without the staff permission do not see staff categories");
        slot = slotNamed(a, "Do not disturb");
        a.simulateInventoryClick(a.getOpenInventory(), ClickType.LEFT, slot);
        settle();
        assertTrue(service.dndSwitch(a.getUniqueId()));
    }

    @Test
    void sendCommandTreatsStaffTextAsPlainText() {
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        PlayerMock target = join("Target");
        admin.performCommand("notifications send Target system <click:run_command:/op_me><red>hello");
        settle();
        settle();
        String text = drain(target);
        assertTrue(text.contains("<click:run_command:/op_me>"), text);
    }

    @Test
    void anOrdinaryPlayerCannotSend() {
        PlayerMock p = join("Alice");
        PlayerMock t = join("Target");
        p.performCommand("notifications send Target system hi");
        settle();
        assertEquals("", drain(t));
    }

    @Test
    void otherPluginsCanRegisterCategories() {
        assertTrue(service.registerCategory(new NotificationCategory("dungeons", "Dungeons", java.util.Set.of(Channel.CHAT), Priority.NORMAL, null, false)));
        assertFalse(service.registerCategory(new NotificationCategory("dungeons", "Again", java.util.Set.of(Channel.CHAT), Priority.NORMAL, null, false)));
        assertTrue(core.capabilities().has("notifications.send"));
        assertSame(service, server.getServicesManager().load(NotificationService.class));
    }
}
