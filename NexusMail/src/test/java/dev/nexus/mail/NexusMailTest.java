package dev.nexus.mail;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.mail.menu.ComposeMenu;
import dev.nexus.mail.menu.InboxMenu;
import dev.nexus.mail.menu.MailViewMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusMailTest {

    private ServerMock server;
    private NexusCore core;
    private NexusMail plugin;
    private MailService mail;
    private TestEconomy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusMail.class);
        mail = plugin.mail();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        config("mail.send-cooldown-seconds", 0);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
        assertNoRawPlaceholders();
    }


    /** Fails when a menu shows text such as "<money_mine>": a placeholder nobody filled in. */
    private void assertNoRawPlaceholders() {
        for (PlayerMock p : server.getOnlinePlayers().stream().filter(o -> o instanceof PlayerMock).map(o -> (PlayerMock) o).toList()) {
            Inventory inv = p.getOpenInventory().getTopInventory();
            if (inv == null || inv.getHolder() == null || inv.getSize() < 9) {
                continue;
            }
            StringBuilder text = new StringBuilder(TextFormatter.plain(p.getOpenInventory().title())).append('\n');
            for (ItemStack item : inv.getContents()) {
                if (item != null && item.getItemMeta() != null) {
                    if (item.getItemMeta().displayName() != null) {
                        text.append(TextFormatter.plain(item.getItemMeta().displayName())).append('\n');
                    }
                    if (item.getItemMeta().lore() != null) {
                        item.getItemMeta().lore().forEach(l -> text.append(TextFormatter.plain(l)).append('\n'));
                    }
                }
            }
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("<[a-z][a-z_]*>").matcher(text);
            if (m.find()) {
                org.junit.jupiter.api.Assertions.fail("unreplaced placeholder " + m.group() + " in the menu of " + p.getName() + ":\n" + text);
            }
        }
    }

    private <T> T result(CompletableFuture<T> future) {
        for (int i = 0; i < 5 && !future.isDone(); i++) {
            settle();
        }
        assertTrue(future.isDone(), "the operation finished");
        return future.join();
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        settle();
        settle();
        drain(p);
        return p;
    }

    private static String drain(PlayerMock player) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = player.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private static Inventory top(PlayerMock p) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        return inv != null ? inv : org.bukkit.Bukkit.createInventory(null, 9);
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null
                ? "" : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private int slotNamed(PlayerMock p, String text) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    private void click(PlayerMock p, String itemName) {
        int slot = slotNamed(p, itemName);
        assertTrue(slot >= 0, "item '" + itemName + "' exists");
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, slot);
        settle();
    }

    private void config(String path, Object value) {
        plugin.settingsFile().set(path, value);
        plugin.settingsFile().save();
        plugin.reload();
    }

    private static Map<Integer, ItemStack> slots(PlayerMock p, int... slots) {
        Map<Integer, ItemStack> out = new LinkedHashMap<>();
        for (int slot : slots) {
            out.put(slot, p.getInventory().getItem(slot).clone());
        }
        return out;
    }

    private Mail firstMail(PlayerMock p) {
        List<Mail> inbox = mail.inbox(p.getUniqueId());
        assertFalse(inbox.isEmpty(), "inbox has mail");
        return inbox.get(0);
    }

    // ------------------------------------------------------------------ basics

    @Test
    void textMailIsDeliveredAndMarkedRead() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        assertEquals(MailResult.OK, result(mail.send(alice, bob.getUniqueId(), "Bob", "hello there", 0, Map.of())));
        assertEquals(1, mail.unread(bob.getUniqueId()));
        assertTrue(drain(bob).contains("new mail"));
        Mail m = firstMail(bob);
        assertEquals("hello there", m.message());
        assertEquals("Alice", m.senderName());
        mail.markRead(bob, m);
        settle();
        assertEquals(0, mail.unread(bob.getUniqueId()));
    }

    @Test
    void mailSurvivesAReloadOfTheCache() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        result(mail.send(alice, bob.getUniqueId(), "Bob", "saved", 0, Map.of()));
        result(mail.refresh(bob.getUniqueId()));
        assertEquals(1, mail.inbox(bob.getUniqueId()).size());
        assertEquals("saved", firstMail(bob).message());
    }

    @Test
    void emptyTooLongAndSelfMailAreRefused() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        assertEquals(MailResult.EMPTY, result(mail.send(alice, bob.getUniqueId(), "Bob", "  ", 0, Map.of())));
        assertEquals(MailResult.TOO_LONG, result(mail.send(alice, bob.getUniqueId(), "Bob", "x".repeat(500), 0, Map.of())));
        assertEquals(MailResult.SELF, result(mail.send(alice, alice.getUniqueId(), "Alice", "me", 0, Map.of())));
        assertEquals(0, mail.inbox(bob.getUniqueId()).size());
    }

    @Test
    void cooldownBetweenMails() {
        config("mail.send-cooldown-seconds", 30);
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        assertEquals(MailResult.OK, result(mail.send(alice, bob.getUniqueId(), "Bob", "one", 0, Map.of())));
        assertEquals(MailResult.ON_COOLDOWN, result(mail.send(alice, bob.getUniqueId(), "Bob", "two", 0, Map.of())));
        assertEquals(1, mail.inbox(bob.getUniqueId()).size());
    }

    // ------------------------------------------------------------------ attachments

    @Test
    void itemsAndMoneyAreTakenAndCollectedOnce() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(3, new ItemStack(Material.DIAMOND, 10));
        economy.balances.put(alice.getUniqueId(), 100.0);
        Map<Integer, ItemStack> offer = slots(alice, 3);
        offer.get(3).setAmount(4);
        assertEquals(MailResult.OK, result(mail.send(alice, bob.getUniqueId(), "Bob", "gift", 25, offer)));
        assertEquals(6, alice.getInventory().getItem(3).getAmount());
        assertEquals(75.0, economy.getBalance(alice), 0.001);
        Mail m = firstMail(bob);
        assertTrue(m.hasUnclaimed());
        assertEquals(MailResult.OK, result(mail.claim(bob, m.id())));
        assertEquals(25.0, economy.getBalance(bob), 0.001);
        assertTrue(bob.getInventory().contains(Material.DIAMOND, 4));
        assertEquals(MailResult.ALREADY_CLAIMED, result(mail.claim(bob, m.id())));
        assertEquals(25.0, economy.getBalance(bob), 0.001);
    }

    @Test
    void twoClaimsInTheSameTickPayOnce() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        economy.balances.put(alice.getUniqueId(), 100.0);
        result(mail.send(alice, bob.getUniqueId(), "Bob", "gift", 40, Map.of()));
        Mail m = firstMail(bob);
        CompletableFuture<MailResult> a = mail.claim(bob, m.id());
        CompletableFuture<MailResult> b = mail.claim(bob, m.id());
        MailResult ra = result(a);
        MailResult rb = result(b);
        assertTrue((ra == MailResult.OK) != (rb == MailResult.OK), "exactly one claim wins: " + ra + " / " + rb);
        assertEquals(40.0, economy.getBalance(bob), 0.001);
    }

    @Test
    void cannotAffordTakesNothing() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.EMERALD, 5));
        economy.balances.put(alice.getUniqueId(), 10.0);
        assertEquals(MailResult.CANNOT_AFFORD, result(mail.send(alice, bob.getUniqueId(), "Bob", "x", 50, slots(alice, 0))));
        assertEquals(5, alice.getInventory().getItem(0).getAmount());
        assertEquals(10.0, economy.getBalance(alice), 0.001);
        assertEquals(0, mail.inbox(bob.getUniqueId()).size());
    }

    @Test
    void postageIsChargedAndBypassable() {
        config("costs.postage", 5);
        config("costs.postage-per-item", 2);
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.COAL, 3));
        economy.balances.put(alice.getUniqueId(), 50.0);
        assertEquals(MailResult.OK, result(mail.send(alice, bob.getUniqueId(), "Bob", "x", 0, slots(alice, 0))));
        assertEquals(43.0, economy.getBalance(alice), 0.001);
        alice.addAttachment(plugin, "nexusmail.bypass.postage", true);
        assertEquals(MailResult.OK, result(mail.send(alice, bob.getUniqueId(), "Bob", "again", 0, Map.of())));
        assertEquals(43.0, economy.getBalance(alice), 0.001);
    }

    @Test
    void itemsThatMovedAreNotSent() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(2, new ItemStack(Material.GOLD_INGOT, 8));
        Map<Integer, ItemStack> offer = slots(alice, 2);
        alice.getInventory().setItem(2, new ItemStack(Material.IRON_INGOT, 8));
        assertEquals(MailResult.ITEMS_CHANGED, result(mail.send(alice, bob.getUniqueId(), "Bob", "x", 0, offer)));
        assertEquals(Material.IRON_INGOT, alice.getInventory().getItem(2).getType());
    }

    @Test
    void blockedMaterialsAndTooManyItemsAreRefused() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.BEDROCK, 1));
        assertEquals(MailResult.BLOCKED_ITEM, result(mail.send(alice, bob.getUniqueId(), "Bob", "x", 0, slots(alice, 0))));
        config("attachments.max-items", 2);
        for (int i = 0; i < 3; i++) {
            alice.getInventory().setItem(i, new ItemStack(Material.STONE, 1 + i));
        }
        assertEquals(MailResult.TOO_MANY_ITEMS, result(mail.send(alice, bob.getUniqueId(), "Bob", "x", 0, slots(alice, 0, 1, 2))));
        assertEquals(3, alice.getInventory().getItem(2).getAmount());
    }

    @Test
    void attachmentPermissionsAreChecked() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        economy.balances.put(alice.getUniqueId(), 100.0);
        alice.addAttachment(plugin, "nexusmail.attach.money", false);
        assertEquals(MailResult.NO_PERMISSION, result(mail.send(alice, bob.getUniqueId(), "Bob", "x", 10, Map.of())));
        assertEquals(100.0, economy.getBalance(alice), 0.001);
    }

    @Test
    void fullInventoryKeepsTheGiftInTheMail() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 3));
        result(mail.send(alice, bob.getUniqueId(), "Bob", "gift", 0, slots(alice, 0)));
        for (int i = 0; i < 36; i++) {
            bob.getInventory().setItem(i, new ItemStack(Material.DIRT, 64));
        }
        Mail m = firstMail(bob);
        assertEquals(MailResult.NO_SPACE, result(mail.claim(bob, m.id())));
        assertTrue(m.hasUnclaimed());
        bob.getInventory().clear();
        assertEquals(MailResult.OK, result(mail.claim(bob, m.id())));
        assertTrue(bob.getInventory().contains(Material.DIAMOND, 3));
    }

    // ------------------------------------------------------------------ blocks, limits, delete

    @Test
    void blockedSendersTakeNothing() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 3));
        result(mail.block(bob.getUniqueId(), alice.getUniqueId(), "Alice"));
        assertEquals(MailResult.RECIPIENT_BLOCKS_YOU, result(mail.send(alice, bob.getUniqueId(), "Bob", "hi", 0, slots(alice, 0))));
        assertEquals(3, alice.getInventory().getItem(0).getAmount());
        result(mail.unblock(bob.getUniqueId(), alice.getUniqueId()));
        assertEquals(MailResult.OK, result(mail.send(alice, bob.getUniqueId(), "Bob", "hi", 0, Map.of())));
    }

    @Test
    void fullInboxGivesTheItemsBack() {
        config("mail.inbox-limit", 1);
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 3));
        assertEquals(MailResult.OK, result(mail.send(alice, bob.getUniqueId(), "Bob", "first", 0, Map.of())));
        assertEquals(MailResult.INBOX_FULL, result(mail.send(alice, bob.getUniqueId(), "Bob", "second", 0, slots(alice, 0))));
        assertEquals(3, countOf(alice, Material.DIAMOND), "the items came back");
        assertEquals(1, mail.inbox(bob.getUniqueId()).size());
    }

    private static int countOf(PlayerMock p, Material type) {
        int n = 0;
        for (ItemStack s : p.getInventory().getStorageContents()) {
            if (s != null && s.getType() == type) {
                n += s.getAmount();
            }
        }
        return n;
    }

    @Test
    void unclaimedGiftsCannotBeDeletedUnlessAllowed() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        economy.balances.put(alice.getUniqueId(), 20.0);
        result(mail.send(alice, bob.getUniqueId(), "Bob", "gift", 10, Map.of()));
        Mail m = firstMail(bob);
        assertEquals(MailResult.HAS_UNCLAIMED, result(mail.delete(bob, m.id())));
        result(mail.claim(bob, m.id()));
        assertEquals(MailResult.OK, result(mail.delete(bob, m.id())));
        assertEquals(0, mail.inbox(bob.getUniqueId()).size());
    }

    @Test
    void clearRemovesOnlyFinishedMail() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        economy.balances.put(alice.getUniqueId(), 20.0);
        result(mail.send(alice, bob.getUniqueId(), "Bob", "read me", 0, Map.of()));
        result(mail.send(alice, bob.getUniqueId(), "Bob", "gift", 10, Map.of()));
        result(mail.send(alice, bob.getUniqueId(), "Bob", "unread", 0, Map.of()));
        for (Mail m : List.copyOf(mail.inbox(bob.getUniqueId()))) {
            if (m.message().equals("read me") || m.message().equals("gift")) {
                mail.markRead(bob, m);
            }
        }
        settle();
        assertEquals(1, result(mail.clearFinished(bob)));
        assertEquals(2, mail.inbox(bob.getUniqueId()).size());
    }

    // ------------------------------------------------------------------ expiry and server mail

    @Test
    void expiredGiftsGoBackToTheSender() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        long now = System.currentTimeMillis();
        Mail old = new Mail(0, bob.getUniqueId(), alice.getUniqueId(), "Alice", "old", 30, List.of(new ItemStack(Material.DIAMOND, 2)),
                now - 2 * 86_400_000L, now - 1000, 0, false, false);
        result(plugin.mail().repository().insert(old, false, 50));
        MailRepository.Purged purged = result(mail.purge());
        assertEquals(1, purged.deleted());
        assertEquals(1, purged.returned());
        result(mail.refresh(alice.getUniqueId()));
        Mail back = firstMail(alice);
        assertEquals(30.0, back.money(), 0.001);
        assertEquals(1, back.items().size());
        assertTrue(back.senderName().equals(plugin.mail().settings().systemName()));
        // The returned mail is never returned a second time.
        assertEquals(0, result(mail.purge()).returned());
    }

    @Test
    void expiredMailWithoutGiftsJustDisappears() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        long now = System.currentTimeMillis();
        result(plugin.mail().repository().insert(new Mail(0, bob.getUniqueId(), alice.getUniqueId(), "Alice", "old", 0, List.of(),
                now - 2 * 86_400_000L, now - 1000, 0, false, false), false, 50));
        MailRepository.Purged purged = result(mail.purge());
        assertEquals(1, purged.deleted());
        assertEquals(0, purged.returned());
    }

    @Test
    void sendAllReachesEveryoneAndNotifiesOnlinePlayers() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        assertEquals(2, result(mail.sendAll(List.of(alice.getUniqueId(), bob.getUniqueId()), "Maintenance tonight")));
        settle();
        assertEquals("Maintenance tonight", firstMail(bob).message());
        assertEquals(plugin.mail().settings().systemName(), firstMail(bob).senderName());
        assertTrue(drain(bob).contains("new mail"));
    }

    @Test
    void joinNoticeMentionsUnreadMail() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        result(mail.send(alice, bob.getUniqueId(), "Bob", "hi", 0, Map.of()));
        java.util.UUID id = bob.getUniqueId();
        bob.disconnect();
        settle();
        PlayerMock again = new PlayerMock(server, "Bob", id);
        server.addPlayer(again);
        settle();
        server.getScheduler().performTicks(100);
        assertTrue(drain(again).contains("unread"), "join notice shown");
    }

    // ------------------------------------------------------------------ commands

    @Test
    void sendAndListCommands() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.performCommand("mail send Bob see you at spawn");
        settle();
        settle();
        assertEquals("see you at spawn", firstMail(bob).message());
        bob.performCommand("mail list");
        String out = drain(bob);
        assertTrue(out.contains("Alice") && out.contains("see you at spawn"), out);
    }

    @Test
    void readAndClaimCommands() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        economy.balances.put(alice.getUniqueId(), 30.0);
        result(mail.send(alice, bob.getUniqueId(), "Bob", "gift", 30, Map.of()));
        long id = firstMail(bob).id();
        drain(bob);
        bob.performCommand("mail read " + id);
        assertTrue(drain(bob).contains("gift"));
        bob.performCommand("mail claim all");
        settle();
        settle();
        assertEquals(30.0, economy.getBalance(bob), 0.001);
    }

    @Test
    void adminCommandsNeedPermission() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.performCommand("mail sendall hello everybody");
        settle();
        assertEquals(0, mail.inbox(bob.getUniqueId()).size());
        alice.addAttachment(plugin, "nexusmail.admin.sendall", true);
        alice.performCommand("mail sendall hello everybody");
        settle();
        settle();
        settle();
        assertEquals(1, mail.inbox(bob.getUniqueId()).size());
    }

    // ------------------------------------------------------------------ menus

    @Test
    void inboxMenuListsMailAndOpensIt() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        result(mail.send(alice, bob.getUniqueId(), "Bob", "menu text", 0, Map.of()));
        bob.performCommand("mail inbox");
        settle();
        assertInstanceOf(InboxMenu.class, top(bob).getHolder());
        int slot = slotNamed(bob, "Alice");
        assertTrue(slot >= 0, "the mail is listed");
        bob.simulateInventoryClick(bob.getOpenInventory(), ClickType.LEFT, slot);
        settle();
        assertInstanceOf(MailViewMenu.class, top(bob).getHolder());
        settle();
        assertEquals(0, mail.unread(bob.getUniqueId()), "opening marks it read");
    }

    @Test
    void viewMenuCollectsTheGiftAndNothingCanBeTakenOut() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 5));
        result(mail.send(alice, bob.getUniqueId(), "Bob", "gift", 0, slots(alice, 0)));
        bob.performCommand("mail read " + firstMail(bob).id());
        new MailViewMenu(plugin, firstMail(bob).id()).open(bob);
        settle();
        int diamond = -1;
        Inventory inv = top(bob);
        for (int i = 0; i < inv.getSize(); i++) {
            if (inv.getItem(i) != null && inv.getItem(i).getType() == Material.DIAMOND) {
                diamond = i;
            }
        }
        assertTrue(diamond >= 0, "attachment is shown");
        bob.simulateInventoryClick(bob.getOpenInventory(), ClickType.LEFT, diamond);
        settle();
        assertFalse(bob.getInventory().contains(Material.DIAMOND), "clicking the display does not hand the item out");
        click(bob, "Collect the gift");
        assertTrue(bob.getInventory().contains(Material.DIAMOND, 5));
    }

    @Test
    void composeMenuAttachesByBottomClickAndSends() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(4, new ItemStack(Material.EMERALD, 12));
        mail.draft(alice.getUniqueId()).recipient(bob.getUniqueId(), "Bob");
        mail.draft(alice.getUniqueId()).message("for you");
        new ComposeMenu(plugin).open(alice);
        settle();
        // Click the stack in the player's own inventory (raw slot 54 + 27 + 4 = hotbar slot 4 below a 6 row menu).
        alice.simulateInventoryClick(alice.getOpenInventory(), ClickType.LEFT, 54 + 27 + 4);
        settle();
        assertEquals(12, alice.getInventory().getItem(4).getAmount(), "nothing leaves the inventory before sending");
        assertEquals(12, mail.draft(alice.getUniqueId()).items().get(4).getAmount(), "the stack is attached");
        click(alice, "Send");
        assertEquals(1, mail.inbox(bob.getUniqueId()).size());
        assertEquals(12, mail.inbox(bob.getUniqueId()).get(0).items().get(0).getAmount());
        assertEquals(0, countOf(alice, Material.EMERALD), "the items left the inventory when sent");
        assertTrue(mail.draft(alice.getUniqueId()).isEmpty(), "draft cleared after sending");
    }

    @Test
    void composeWithoutRecipientAsksForOne() {
        PlayerMock alice = join("Alice");
        new ComposeMenu(plugin).open(alice);
        settle();
        drain(alice);
        click(alice, "Send");
        assertTrue(drain(alice).contains("Choose who"));
    }

    @Test
    void blockListMenuUnblocks() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        result(mail.block(bob.getUniqueId(), alice.getUniqueId(), "Alice"));
        bob.performCommand("mail blocks");
        settle();
        settle();
        int slot = slotNamed(bob, "Alice");
        assertTrue(slot >= 0, "blocked player listed");
        bob.simulateInventoryClick(bob.getOpenInventory(), ClickType.LEFT, slot);
        settle();
        settle();
        assertEquals(MailResult.OK, result(mail.send(alice, bob.getUniqueId(), "Bob", "hi", 0, Map.of())));
    }
}
