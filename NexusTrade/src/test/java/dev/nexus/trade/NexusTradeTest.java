package dev.nexus.trade;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.trade.event.TradeStartEvent;
import dev.nexus.trade.menu.TradeMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusTradeTest {

    private ServerMock server;
    private NexusCore core;
    private NexusTrade plugin;
    private TradeService trade;
    private TestEconomy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusTrade.class);
        trade = plugin.trade();
        trade.settler().saver = p -> { }; // MockBukkit cannot write player data
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        config("trade.request-cooldown-seconds", 0);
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

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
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

    private TradeSession start(PlayerMock a, PlayerMock b) {
        assertEquals(TradeResult.OK, trade.request(a, b));
        assertEquals(TradeResult.OK, trade.accept(b, a.getUniqueId()));
        settle();
        TradeSession s = trade.sessionOf(a.getUniqueId());
        assertNotNull(s);
        return s;
    }

    /** Both accept and the countdown runs out. */
    private void finishTrade(PlayerMock a, PlayerMock b) {
        assertEquals(TradeResult.OK, trade.toggleReady(a));
        assertEquals(TradeResult.OK, trade.toggleReady(b));
        for (int i = 0; i < 6 && trade.isTrading(a.getUniqueId()); i++) {
            trade.tick();
        }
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

    // ------------------------------------------------------------------ requests

    @Test
    void requestAcceptOpensTheWindowForBoth() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        assertEquals(TradeResult.OK, trade.request(alice, bob));
        assertTrue(drain(bob).contains("wants to trade"));
        assertFalse(trade.isTrading(alice.getUniqueId()));
        assertEquals(TradeResult.OK, trade.accept(bob, null));
        settle();
        assertTrue(trade.isTrading(alice.getUniqueId()) && trade.isTrading(bob.getUniqueId()));
        assertInstanceOf(TradeMenu.class, top(alice).getHolder());
        assertInstanceOf(TradeMenu.class, top(bob).getHolder());
    }

    @Test
    void deniedAndMutualRequests() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        assertEquals(TradeResult.OK, trade.request(alice, bob));
        assertEquals(TradeResult.OK, trade.deny(bob, alice.getUniqueId()));
        assertEquals(TradeResult.NO_REQUEST, trade.accept(bob, alice.getUniqueId()));
        assertTrue(drain(alice).contains("declined"));
        // Both ask each other: the second request starts the trade.
        assertEquals(TradeResult.OK, trade.request(alice, bob));
        assertEquals(TradeResult.OK, trade.request(bob, alice));
        assertTrue(trade.isTrading(alice.getUniqueId()));
    }

    @Test
    void requestRules() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        PlayerMock carol = join("Carol");
        assertEquals(TradeResult.SELF, trade.request(alice, alice));
        trade.setRequestsDisabled(bob.getUniqueId(), true);
        assertEquals(TradeResult.TARGET_OFF, trade.request(alice, bob));
        trade.setRequestsDisabled(bob.getUniqueId(), false);
        assertEquals(TradeResult.OK, trade.request(alice, bob));
        assertEquals(TradeResult.ALREADY_REQUESTED, trade.request(alice, carol));
        assertEquals(TradeResult.OK, trade.withdrawRequest(alice));
        assertEquals(TradeResult.NO_REQUEST, trade.accept(bob, null));
        start(alice, bob);
        assertEquals(TradeResult.ALREADY_TRADING, trade.request(alice, carol));
        assertEquals(TradeResult.TARGET_TRADING, trade.request(carol, bob));
    }

    @Test
    void requestCooldownAndPreferenceIsSaved() {
        config("trade.request-cooldown-seconds", 30);
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        PlayerMock carol = join("Carol");
        assertEquals(TradeResult.OK, trade.request(alice, bob));
        trade.withdrawRequest(alice);
        assertEquals(TradeResult.ON_COOLDOWN, trade.request(alice, carol));
        trade.setRequestsDisabled(carol.getUniqueId(), true);
        settle();
        assertEquals("true", core.players().getData(carol.getUniqueId(), "trade", "requests-off").join().orElse(""));
    }

    @Test
    void distanceAndWorldRules() {
        server.addSimpleWorld("nether");
        config("trade.max-distance", 10);
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.teleport(new Location(server.getWorld("world"), 0, 64, 0));
        bob.teleport(new Location(server.getWorld("world"), 50, 64, 0));
        assertEquals(TradeResult.TOO_FAR, trade.request(alice, bob));
        bob.teleport(new Location(server.getWorld("world"), 5, 64, 0));
        assertEquals(TradeResult.OK, trade.request(alice, bob));
        config("trade.disabled-worlds", List.of("world"));
        assertEquals(TradeResult.WORLD_DISABLED, trade.request(bob, alice));
    }

    @Test
    void movingApartCancelsTheTrade() {
        config("trade.max-distance", 10);
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.teleport(new Location(server.getWorld("world"), 0, 64, 0));
        bob.teleport(new Location(server.getWorld("world"), 5, 64, 0));
        start(alice, bob);
        bob.setLocation(new Location(server.getWorld("world"), 80, 64, 0)); // moved without closing the window
        trade.tick();
        assertFalse(trade.isTrading(alice.getUniqueId()));
        String said = drain(alice);
        assertTrue(said.contains("too far"), said);
    }

    @Test
    void anotherPluginCanCancelTheStart() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        server.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onStart(TradeStartEvent event) {
                event.setCancelled(true);
            }
        }, plugin);
        trade.request(alice, bob);
        assertEquals(TradeResult.CANCELLED_BY_PLUGIN, trade.accept(bob, null));
        assertFalse(trade.isTrading(alice.getUniqueId()));
    }

    // ------------------------------------------------------------------ completing

    @Test
    void itemsAndMoneyChangeHandsAfterTheCountdown() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(2, new ItemStack(Material.DIAMOND, 10));
        bob.getInventory().setItem(5, new ItemStack(Material.EMERALD, 7));
        economy.balances.put(bob.getUniqueId(), 200.0);
        start(alice, bob);
        assertEquals(TradeResult.OK, trade.offerItem(alice, 2, true)); // one diamond
        assertEquals(TradeResult.OK, trade.offerItem(alice, 2, true)); // two
        assertEquals(TradeResult.OK, trade.offerItem(bob, 5, false));
        assertEquals(TradeResult.OK, trade.setMoney(bob, 50));
        assertEquals(10, alice.getInventory().getItem(2).getAmount(), "nothing taken while offering");
        assertEquals(TradeResult.OK, trade.toggleReady(alice));
        assertEquals(TradeResult.OK, trade.toggleReady(bob));
        trade.tick();
        trade.tick();
        assertTrue(trade.isTrading(alice.getUniqueId()), "still counting");
        trade.tick();
        trade.tick();
        assertFalse(trade.isTrading(alice.getUniqueId()), "done");
        assertEquals(8, countOf(alice, Material.DIAMOND));
        assertEquals(7, countOf(alice, Material.EMERALD));
        assertEquals(2, countOf(bob, Material.DIAMOND));
        assertEquals(0, countOf(bob, Material.EMERALD));
        assertEquals(50.0, economy.getBalance(alice), 0.001);
        assertEquals(150.0, economy.getBalance(bob), 0.001);
        assertTrue(drain(alice).contains("complete"));
        assertEquals(1, trade.completedCount());
    }

    @Test
    void changingAnOfferResetsTheAccepts() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.IRON_INGOT, 20));
        TradeSession s = start(alice, bob);
        trade.offerItem(alice, 0, true); // one iron ingot
        trade.toggleReady(alice);
        trade.toggleReady(bob);
        assertTrue(s.countdown() > 0);
        trade.tick();
        trade.offerItem(alice, 0, true); // two: changes the amount
        assertFalse(s.a().ready() || s.b().ready());
        assertEquals(0, s.countdown());
        for (int i = 0; i < 10; i++) {
            trade.tick();
        }
        assertTrue(trade.isTrading(alice.getUniqueId()), "without new accepts nothing happens");
        assertEquals(20, countOf(alice, Material.IRON_INGOT));
    }

    @Test
    void nothingOfferedCannotBeAccepted() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        start(alice, bob);
        assertEquals(TradeResult.NOTHING_OFFERED, trade.toggleReady(alice));
    }

    @Test
    void closingTheWindowCancelsAndTakesNothing() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.GOLD_INGOT, 5));
        start(alice, bob);
        trade.offerItem(alice, 0, false);
        trade.toggleReady(bob);
        alice.closeInventory();
        settle();
        assertFalse(trade.isTrading(bob.getUniqueId()));
        assertEquals(5, countOf(alice, Material.GOLD_INGOT));
        assertTrue(drain(bob).contains("closed the window"));
    }

    @Test
    void quittingAndDyingCancel() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        PlayerMock carol = join("Carol");
        PlayerMock dave = join("Dave");
        start(alice, bob);
        bob.disconnect();
        settle();
        assertFalse(trade.isTrading(alice.getUniqueId()));
        start(carol, dave);
        server.getPluginManager().callEvent(new PlayerDeathEvent(dave, org.bukkit.damage.DamageSource.builder(org.bukkit.damage.DamageType.GENERIC).build(),
                List.of(), 0, Component.empty(), false));
        assertFalse(trade.isTrading(carol.getUniqueId()));
    }

    @Test
    void movedItemsAreDroppedFromTheOfferAndBothMustAcceptAgain() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(1, new ItemStack(Material.DIAMOND, 3));
        TradeSession s = start(alice, bob);
        trade.offerItem(alice, 1, false);
        trade.toggleReady(alice);
        trade.toggleReady(bob);
        alice.getInventory().setItem(1, null); // dropped or put in a chest
        trade.tick();
        assertTrue(s.a().items().isEmpty());
        assertFalse(s.a().ready());
        assertTrue(drain(alice).contains("no longer available"));
        assertTrue(trade.isTrading(alice.getUniqueId()));
    }

    @Test
    void aSwappedStackIsCaughtBeforeAnythingMoves() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(1, new ItemStack(Material.DIAMOND, 3));
        bob.getInventory().setItem(0, new ItemStack(Material.EMERALD, 1));
        start(alice, bob);
        trade.offerItem(alice, 1, false);
        trade.offerItem(bob, 0, false);
        trade.toggleReady(alice);
        trade.toggleReady(bob);
        // Swap the stack for another item while both have accepted.
        alice.getInventory().setItem(1, new ItemStack(Material.DIRT, 3));
        trade.tick(); // validation notices it and resets
        assertEquals(3, countOf(alice, Material.DIRT));
        assertEquals(0, countOf(bob, Material.DIAMOND));
        assertEquals(1, countOf(bob, Material.EMERALD));
    }

    @Test
    void noRoomRollsEverythingBack() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        // Alice offers 3 of a stack of 3 diamonds and receives 128 dirt (two stacks): she has only one free slot.
        alice.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 3));
        for (int i = 1; i < 35; i++) {
            alice.getInventory().setItem(i, new ItemStack(Material.STONE, 64));
        }
        bob.getInventory().setItem(0, new ItemStack(Material.DIRT, 64));
        bob.getInventory().setItem(1, new ItemStack(Material.DIRT, 64));
        economy.balances.put(bob.getUniqueId(), 100.0);
        start(alice, bob);
        trade.offerItem(alice, 0, false);
        trade.offerItem(bob, 0, false);
        trade.offerItem(bob, 1, false);
        trade.setMoney(bob, 40);
        // Alice's slot 0 frees up (1 slot) + slot 35 is empty = 2 free slots, so the dirt fits. Take that room away:
        alice.getInventory().setItem(35, new ItemStack(Material.STONE, 64));
        finishTrade(alice, bob);
        // After giving the diamonds Alice has one free slot, but needs two for the dirt.
        assertEquals(3, countOf(alice, Material.DIAMOND), "diamonds came back");
        assertEquals(128, countOf(bob, Material.DIRT), "dirt came back");
        assertEquals(100.0, economy.getBalance(bob), 0.001, "money refunded");
        assertEquals(0.0, economy.getBalance(alice), 0.001);
        assertFalse(trade.isTrading(alice.getUniqueId()));
        assertTrue(drain(alice).contains("not enough room"));
    }

    @Test
    void moneyThatIsSpentBeforeTheEndRemovesTheOffer() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        economy.balances.put(alice.getUniqueId(), 100.0);
        TradeSession s = start(alice, bob);
        assertEquals(TradeResult.OK, trade.setMoney(alice, 80));
        trade.toggleReady(alice);
        trade.toggleReady(bob);
        economy.balances.put(alice.getUniqueId(), 10.0);
        trade.tick();
        assertEquals(0.0, s.a().money(), 0.001);
        assertFalse(s.a().ready());
    }

    @Test
    void moneyRulesAreChecked() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        economy.balances.put(alice.getUniqueId(), 100.0);
        start(alice, bob);
        assertEquals(TradeResult.CANNOT_AFFORD, trade.setMoney(alice, 500));
        assertEquals(TradeResult.BAD_MONEY, trade.setMoney(alice, -5));
        assertEquals(TradeResult.BAD_MONEY, trade.setMoney(alice, Double.NaN));
        config("money.max", 20);
        // reload cancels the trade; start again
        start(alice, bob);
        assertEquals(TradeResult.BAD_MONEY, trade.setMoney(alice, 50));
        assertEquals(TradeResult.OK, trade.setMoney(alice, 20));
        alice.addAttachment(plugin, "nexustrade.money", false);
        assertEquals(TradeResult.NO_PERMISSION, trade.setMoney(alice, 10));
    }

    @Test
    void taxAndFeeAreApplied() {
        config("money.tax-percent", 10);
        config("costs.fee", 5);
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        economy.balances.put(alice.getUniqueId(), 100.0);
        economy.balances.put(bob.getUniqueId(), 20.0);
        start(alice, bob);
        trade.setMoney(alice, 50);
        alice.getInventory().setItem(0, new ItemStack(Material.COAL, 1));
        trade.offerItem(alice, 0, false);
        finishTrade(alice, bob);
        assertEquals(45.0, economy.getBalance(alice), 0.001, "100 - 50 offered - 5 fee");
        assertEquals(20.0 - 5.0 + 45.0, economy.getBalance(bob), 0.001, "20 - 5 fee + 50 minus 10% tax");
        assertEquals(1, countOf(bob, Material.COAL));
    }

    @Test
    void depositFailureUndoesTheTrade() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 2));
        economy.balances.put(alice.getUniqueId(), 50.0);
        economy.balances.put(bob.getUniqueId(), 50.0);
        start(alice, bob);
        trade.offerItem(alice, 0, false);
        trade.setMoney(alice, 25);
        trade.setMoney(bob, 10);
        economy.failDepositsFor = alice.getUniqueId(); // Alice can't receive Bob's 10
        finishTrade(alice, bob);
        assertEquals(2, countOf(alice, Material.DIAMOND), "the items go back at once");
        assertEquals(0, countOf(bob, Material.DIAMOND));
        // the refund to Alice is refused too, so the money stays in escrow instead of being lost
        assertEquals(1, trade.settler().unfinishedCount());
        economy.failDepositsFor = null;
        assertEquals(1, trade.settler().recoverAll(), "the next recovery pass pays everybody back");
        assertEquals(50.0, economy.getBalance(bob), 0.001);
        assertEquals(50.0, economy.getBalance(alice), 0.001);
        assertEquals(0.0, economy.getBalance(org.bukkit.Bukkit.getOfflinePlayer(TradeSettler.ESCROW)), 0.001, "escrow is empty again");
        assertEquals(0, trade.settler().unfinishedCount());
        assertEquals(0, trade.completedCount());
    }

    @Test
    void blockedAndTooManyItemsAreRefused() {
        config("items.max-items", 2);
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.BEDROCK, 1));
        for (int i = 1; i <= 3; i++) {
            alice.getInventory().setItem(i, new ItemStack(Material.STONE, i));
        }
        start(alice, bob);
        assertEquals(TradeResult.BLOCKED_ITEM, trade.offerItem(alice, 0, false));
        assertEquals(TradeResult.OK, trade.offerItem(alice, 1, false));
        assertEquals(TradeResult.OK, trade.offerItem(alice, 2, false));
        assertEquals(TradeResult.TOO_MANY_ITEMS, trade.offerItem(alice, 3, false));
        assertEquals(TradeResult.NO_ITEM, trade.offerItem(alice, 30, false));
    }

    @Test
    void completedTradesAreLogged() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 2));
        economy.balances.put(bob.getUniqueId(), 10.0);
        start(alice, bob);
        trade.offerItem(alice, 0, false);
        trade.setMoney(bob, 10);
        finishTrade(alice, bob);
        settle();
        List<TradeRepository.Entry> history = trade.repository().history(alice.getUniqueId(), 10).join();
        assertEquals(1, history.size());
        assertEquals("2x DIAMOND", history.get(0).aItems());
        assertEquals(10.0, history.get(0).bMoney(), 0.001);
        assertEquals(1, trade.repository().history(bob.getUniqueId(), 10).join().size());
        assertTrue(trade.repository().history(server.addPlayer("Eve").getUniqueId(), 10).join().isEmpty());
    }

    @Test
    void reloadCancelsRunningTradesWithoutLoss() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 2));
        start(alice, bob);
        trade.offerItem(alice, 0, false);
        config("trade.countdown-seconds", 1);
        assertFalse(trade.isTrading(alice.getUniqueId()));
        assertEquals(2, countOf(alice, Material.DIAMOND));
    }

    // ------------------------------------------------------------------ menus and commands

    @Test
    void menuOffersByBottomClickAndTakesBackByClickingTheOffer() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(4, new ItemStack(Material.EMERALD, 12));
        TradeSession s = start(alice, bob);
        alice.simulateInventoryClick(alice.getOpenInventory(), ClickType.LEFT, 54 + 27 + 4);
        settle();
        assertEquals(12, s.a().items().get(4).getAmount());
        assertEquals(12, alice.getInventory().getItem(4).getAmount(), "still in the inventory");
        assertEquals(Material.EMERALD, top(alice).getItem(9).getType(), "shown in my first slot");
        assertEquals(Material.EMERALD, top(bob).getItem(14).getType(), "bob sees it on the right side");
        // Bob clicking the other player's offer does nothing.
        bob.simulateInventoryClick(bob.getOpenInventory(), ClickType.LEFT, 14);
        settle();
        assertEquals(12, s.a().items().get(4).getAmount());
        // Alice takes it back.
        alice.simulateInventoryClick(alice.getOpenInventory(), ClickType.LEFT, 9);
        settle();
        assertTrue(s.a().items().isEmpty());
        assertEquals(12, alice.getInventory().getItem(4).getAmount());
    }

    @Test
    void acceptButtonsDriveTheTrade() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.getInventory().setItem(0, new ItemStack(Material.DIAMOND, 1));
        TradeSession s = start(alice, bob);
        trade.offerItem(alice, 0, false);
        settle();
        click(alice, "Accept");
        assertTrue(s.a().ready());
        click(bob, "Accept");
        assertTrue(s.bothReady());
        StringBuilder lore = new StringBuilder();
        var info = top(alice).getItem(4);
        info.getItemMeta().lore().forEach(l -> lore.append(TextFormatter.plain(l)).append('\n'));
        assertTrue(lore.toString().contains("Trading in"), "countdown shown: " + lore);
        for (int i = 0; i < 4; i++) {
            trade.tick();
        }
        settle();
        assertEquals(1, countOf(bob, Material.DIAMOND));
        assertEquals(0, countOf(alice, Material.DIAMOND));
    }

    @Test
    void cancelButtonCancelsForBoth() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        start(alice, bob);
        click(alice, "Cancel the trade");
        assertFalse(trade.isTrading(bob.getUniqueId()));
        assertTrue(drain(bob).contains("cancelled"));
    }

    @Test
    void commandsWork() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.performCommand("trade Bob");
        assertTrue(drain(bob).contains("wants to trade"));
        bob.performCommand("trade accept");
        settle();
        assertTrue(trade.isTrading(alice.getUniqueId()));
        alice.performCommand("trade cancel");
        assertFalse(trade.isTrading(bob.getUniqueId()));
        bob.performCommand("trade toggle");
        assertTrue(trade.requestsDisabled(bob.getUniqueId()));
        alice.performCommand("trade request Bob");
        assertTrue(drain(alice).contains("does not accept"));
    }

    @Test
    void startMenuAndPickerWork() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        alice.performCommand("trade");
        settle();
        click(alice, "Ask a player");
        assertTrue(slotNamed(alice, "Bob") >= 0);
        click(alice, "Bob");
        assertTrue(drain(bob).contains("wants to trade"));
        bob.performCommand("trade requests");
        settle();
        click(bob, "Alice");
        settle();
        assertTrue(trade.isTrading(alice.getUniqueId()));
    }

    @Test
    void adminForceCancelNeedsPermission() {
        PlayerMock alice = join("Alice");
        PlayerMock bob = join("Bob");
        PlayerMock admin = join("Admin");
        start(alice, bob);
        admin.performCommand("trade forcecancel Alice");
        assertTrue(trade.isTrading(alice.getUniqueId()));
        admin.addAttachment(plugin, "nexustrade.admin.cancel", true);
        admin.performCommand("trade forcecancel Alice");
        assertFalse(trade.isTrading(alice.getUniqueId()));
    }
}
