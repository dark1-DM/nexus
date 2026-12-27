package dev.nexus.auction;

import dev.nexus.auction.menu.AuctionMenu;
import dev.nexus.auction.menu.CollectionMenu;
import dev.nexus.auction.menu.HistoryMenu;
import dev.nexus.auction.menu.MyListingsMenu;
import dev.nexus.core.NexusCore;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.util.InventoryUtil;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusAuctionTest {

    private ServerMock server;
    private NexusCore core;
    private NexusAuction plugin;
    private TestEconomy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        core.economy().configure("#,##0.00", "$", true);
        plugin = MockBukkit.load(NexusAuction.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    /** Runs ticks and database work until the future is done (auction actions finish on a later tick). */
    private <T> T await(java.util.concurrent.CompletableFuture<T> future) throws Exception {
        for (int i = 0; i < 200 && !future.isDone(); i++) {
            settle();
        }
        return future.get(1, TimeUnit.SECONDS);
    }

    /** Lets queued database writes and their main-thread follow-ups finish. */
    private void flush() throws Exception {
        for (int i = 0; i < 4; i++) {
            settle();
        }
    }

    private PlayerMock join(String name, double money) throws Exception {
        PlayerMock p = server.addPlayer(name);
        settle();
        economy.balances.put(p.getUniqueId(), money);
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

    private static String drain(ConsoleCommandSenderMock console) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = console.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    private static Inventory top(PlayerMock p) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        return inv != null ? inv : org.bukkit.Bukkit.createInventory(null, 9);
    }

    private static InventoryHolder holder(PlayerMock p) {
        return top(p).getHolder();
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null
                ? "" : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private static int slotNamed(PlayerMock p, String text) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    private static int slotOf(PlayerMock p, Material m) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (inv.getItem(i) != null && inv.getItem(i).getType() == m) {
                return i;
            }
        }
        return -1;
    }

    private void click(PlayerMock p, int slot, ClickType type) {
        assertTrue(slot >= 0, "slot exists");
        p.simulateInventoryClick(p.getOpenInventory(), type, slot);
        server.getScheduler().performTicks(1);
    }

    private void click(PlayerMock p, String itemName) {
        click(p, slotNamed(p, itemName), ClickType.LEFT);
    }

    private int count(PlayerMock p, Material m) {
        return InventoryUtil.count(p.getInventory(), ItemStack.of(m));
    }

    private Listing list(PlayerMock seller, Material m, int amount, String price) throws Exception {
        List<Listing> before = plugin.auctions().activeBy(seller.getUniqueId());
        seller.getInventory().setItemInMainHand(ItemStack.of(m, amount));
        seller.performCommand("ah sell " + price);
        flush();
        drain(seller);
        // Found by id, not as the newest: two listings can be created in the same millisecond.
        return plugin.auctions().activeBy(seller.getUniqueId()).stream()
                .filter(l -> before.stream().noneMatch(old -> old.id().equals(l.id())))
                .findFirst().orElseThrow();
    }

    /** Overwrites a stored listing's timestamps, so that ordering does not depend on how fast the test runs. */
    private void stamp(Listing listing, long createdAt, long closedAt) throws Exception {
        assertEquals(1, await(core.database().updateAsync("UPDATE " + core.database().table("auction_listings")
                + " SET created_at = ?, closed_at = ? WHERE id = ?", createdAt, closedAt, listing.id())));
    }

    @Test
    void parsesPrices() {
        assertEquals(250, AuctionService.parsePrice("250"), 0.001);
        assertEquals(1500, AuctionService.parsePrice("1.5k"), 0.001);
        assertEquals(2_000_000, AuctionService.parsePrice("2M"), 0.001);
        assertEquals(1_000, AuctionService.parsePrice("1,000"), 0.001);
        for (String bad : List.of("abc", "-5", "0", "NaN", "Infinity", "")) {
            assertTrue(Double.isNaN(AuctionService.parsePrice(bad)), bad);
        }
    }

    @Test
    void listValidatesAndPersists() throws Exception {
        PlayerMock s = join("Seller", 0);
        s.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND, 10));
        s.performCommand("ah sell 0.5");
        flush();
        assertTrue(drain(s).contains("price must be between"));
        s.performCommand("ah sell 100 11");
        flush();
        assertTrue(drain(s).contains("don't have that many"));
        s.performCommand("ah sell 1k 4");
        flush();
        assertTrue(drain(s).contains("Listed 4× Diamond for $1,000.00"));
        assertEquals(6, s.getInventory().getItemInMainHand().getAmount());
        s.getInventory().setItemInMainHand(ItemStack.of(Material.BEDROCK));
        s.performCommand("ah sell 10");
        flush();
        assertTrue(drain(s).contains("can't be sold"));
        s.getInventory().setItemInMainHand(null);
        s.performCommand("ah sell 10");
        flush();
        assertTrue(drain(s).contains("Hold the item"));

        // Limit of 5 active listings.
        for (int i = 0; i < 4; i++) {
            s.getInventory().setItemInMainHand(ItemStack.of(Material.STONE));
            s.performCommand("ah sell 10");
            flush();
        }
        drain(s);
        s.getInventory().setItemInMainHand(ItemStack.of(Material.STONE));
        s.performCommand("ah sell 10");
        flush();
        assertTrue(drain(s).contains("already have 5 active listings"));
        assertEquals(Material.STONE, s.getInventory().getItemInMainHand().getType(), "item kept");

        settle();
        List<Listing> stored = new ListingRepository(core.database(), plugin.getLogger()).loadOpen();
        assertEquals(5, stored.size());
        Listing diamonds = stored.getFirst();
        assertEquals(Material.DIAMOND, diamonds.item().getType());
        assertEquals(4, diamonds.item().getAmount());
        assertEquals(1000, diamonds.price(), 0.001);
        assertEquals("5", core.placeholders().resolve(s, "auction_listings"));
    }

    @Test
    void buyPaysSellerMinusTaxAndPreventsDoubleBuy() throws Exception {
        PlayerMock s = join("Seller", 0);
        PlayerMock b = join("Buyer", 150);
        PlayerMock c = join("Late", 1000);
        Listing l = list(s, Material.DIAMOND_SWORD, 1, "100");

        assertEquals(AuctionResult.OWN_LISTING, await(plugin.auctions().buy(s, l.id())));
        assertEquals(AuctionResult.BOUGHT, await(plugin.auctions().buy(b, l.id())));
        assertEquals(1, count(b, Material.DIAMOND_SWORD));
        assertEquals(50, economy.getBalance(b), 0.001);
        assertEquals(95, economy.getBalance(s), 0.001, "5% sales tax");
        assertTrue(drain(s).contains("Buyer bought your 1× Diamond Sword! You received $95.00"));

        assertEquals(AuctionResult.NOT_FOUND, await(plugin.auctions().buy(c, l.id())), "already sold");
        assertEquals(1000, economy.getBalance(c), 0.001);
        settle();
        assertTrue(new ListingRepository(core.database(), plugin.getLogger()).loadOpen().isEmpty(), "sold + notified");
    }

    @Test
    void buyFailuresChargeNothing() throws Exception {
        PlayerMock s = join("Seller", 0);
        PlayerMock b = join("Poor", 10);
        Listing l = list(s, Material.EMERALD, 5, "50");
        assertEquals(AuctionResult.NOT_ENOUGH_MONEY, await(plugin.auctions().buy(b, l.id())));
        economy.balances.put(b.getUniqueId(), 100.0);
        for (int i = 0; i < 36; i++) {
            b.getInventory().setItem(i, ItemStack.of(Material.STICK, 64));
        }
        assertEquals(AuctionResult.INVENTORY_FULL, await(plugin.auctions().buy(b, l.id())));
        assertEquals(100, economy.getBalance(b), 0.001);
        b.getInventory().clear();
        economy.failDepositsFor = s.getUniqueId();
        assertEquals(AuctionResult.PAYMENT_FAILED, await(plugin.auctions().buy(b, l.id())));
        economy.failDepositsFor = null;
        assertEquals(100, economy.getBalance(b), 0.001, "refunded");
        assertEquals(0, count(b, Material.EMERALD));
        assertTrue(plugin.auctions().get(l.id()).orElseThrow().isActive(), "still for sale");
    }

    @Test
    void cancelExpireAndCollect() throws Exception {
        PlayerMock s = join("Seller", 0);
        Listing a = list(s, Material.GOLD_INGOT, 8, "80");
        s.performCommand("ah cancel " + a.shortId());
        flush();
        assertTrue(drain(s).contains("Listing cancelled; 8× Gold Ingot returned to you"));
        assertEquals(8, count(s, Material.GOLD_INGOT));

        PlayerMock other = join("Other", 0);
        Listing b = list(s, Material.GOLD_INGOT, 8, "80");
        other.performCommand("ah cancel " + b.shortId());
        flush();
        assertTrue(drain(other).contains("only cancel your own"));

        // Expiry moves the item to the collection box.
        Listing c = list(s, Material.IRON_INGOT, 3, "30");
        assertEquals(0, plugin.auctions().expireDue(System.currentTimeMillis()));
        assertEquals(2, plugin.auctions().expireDue(c.expiresAt() + 1));
        flush();
        assertTrue(drain(s).contains("expired"));
        assertEquals(2, plugin.auctions().returns(s.getUniqueId()).size());
        assertTrue(plugin.auctions().activeBy(s.getUniqueId()).isEmpty());
        assertEquals(AuctionResult.NOT_FOUND, await(plugin.auctions().buy(other, c.id())));

        // Claim with a full inventory fails, then claim-all works.
        for (int i = 0; i < 36; i++) {
            s.getInventory().setItem(i, ItemStack.of(Material.STICK, 64));
        }
        assertEquals(AuctionResult.INVENTORY_FULL, await(plugin.auctions().claim(s, c.id())));
        s.getInventory().clear();
        int[] r = await(plugin.auctions().claimAll(s));
        assertEquals(2, r[0]);
        assertEquals(8, count(s, Material.GOLD_INGOT));
        assertEquals(3, count(s, Material.IRON_INGOT));
        settle();
        assertTrue(new ListingRepository(core.database(), plugin.getLogger()).loadOpen().isEmpty());
    }

    @Test
    void adminCancelGoesToOfflineSellersBox() throws Exception {
        PlayerMock s = join("Seller", 0);
        Listing l = list(s, Material.ELYTRA, 1, "5k");
        UUID id = s.getUniqueId();
        s.disconnect();
        settle();
        ConsoleCommandSenderMock console = server.getConsoleSender();
        server.dispatchCommand(console, "ah cancel " + l.shortId());
        flush();
        assertTrue(drain(console).contains("Removed Seller's listing of 1× Elytra; it is in their collection box"));
        assertEquals(1, plugin.auctions().returns(id).size());
    }

    @Test
    void offlineSellerIsToldOnJoin() throws Exception {
        PlayerMock s = join("Away", 0);
        Listing l = list(s, Material.TOTEM_OF_UNDYING, 1, "200");
        UUID id = s.getUniqueId();
        s.disconnect();
        settle();
        PlayerMock b = join("Buyer", 500);
        assertEquals(AuctionResult.BOUGHT, await(plugin.auctions().buy(b, l.id())));
        assertEquals(190, economy.balances.get(id), 0.001, "paid while offline");
        settle();
        // Still pending notification after a restart.
        assertEquals(1, new ListingRepository(core.database(), plugin.getLogger()).loadOpen().size());
        PlayerMock back = new PlayerMock(server, "Away", id);
        server.addPlayer(back);
        settle();
        server.getScheduler().performTicks(45);
        String msg = drain(back);
        assertTrue(msg.contains("While you were away you sold 1 listings for $190.00"), msg);
        settle();
        assertTrue(new ListingRepository(core.database(), plugin.getLogger()).loadOpen().isEmpty());
    }

    @Test
    void consoleAndTabCompletion() throws Exception {
        ConsoleCommandSenderMock console = server.getConsoleSender();
        server.dispatchCommand(console, "ah");
        assertTrue(drain(console).contains("NexusAuction - commands"));
        server.dispatchCommand(console, "ah sell 10");
        assertTrue(drain(console).contains("Only players"));
        PlayerMock s = join("Tab", 0);
        Listing l = list(s, Material.DIAMOND, 1, "10");
        server.dispatchCommand(console, "ah info " + l.shortId());
        String info = drain(console);
        assertTrue(info.contains("1× Diamond") && info.contains("Seller: Tab"), info);
        Command ah = server.getCommandMap().getCommand("ah");
        assertNotNull(server.getCommandMap().getCommand("auction"));
        assertEquals(List.of(l.shortId()), ah.tabComplete(s, "ah", new String[]{"cancel", ""}));
        List<String> subs = ah.tabComplete(s, "ah", new String[]{""});
        assertTrue(subs.containsAll(List.of("sell", "search", "listings", "collect", "cancel")), subs.toString());
        assertFalse(subs.contains("reload"));
    }

    @Test
    void browseBuyThroughMenu() throws Exception {
        PlayerMock s = join("Seller", 0);
        list(s, Material.DIAMOND, 2, "100");
        list(s, Material.EMERALD, 1, "10");
        PlayerMock b = join("Buyer", 500);
        b.performCommand("ah");
        assertInstanceOf(AuctionMenu.class, holder(b));
        assertTrue(slotOf(b, Material.DIAMOND) >= 0 && slotOf(b, Material.EMERALD) >= 0);

        click(b, "Sort");
        assertEquals(AuctionSort.CHEAPEST, ((AuctionMenu) holder(b)).sort());
        assertTrue(slotOf(b, Material.EMERALD) < slotOf(b, Material.DIAMOND), "cheapest first");

        click(b, "Search");
        assertTrue(core.chatInput().submit(b, "diam"));
        server.getScheduler().performTicks(1);
        assertInstanceOf(AuctionMenu.class, holder(b));
        assertEquals("diam", ((AuctionMenu) holder(b)).search());
        assertTrue(slotOf(b, Material.EMERALD) < 0);
        click(b, "Clear search");
        assertTrue(slotOf(b, Material.EMERALD) >= 0);

        click(b, slotOf(b, Material.DIAMOND), ClickType.LEFT);
        assertInstanceOf(ConfirmMenu.class, holder(b));
        click(b, "Cancel");
        assertEquals(500, economy.getBalance(b), 0.001);
        click(b, slotOf(b, Material.DIAMOND), ClickType.LEFT);
        click(b, "Confirm");
        flush();
        assertEquals(2, count(b, Material.DIAMOND));
        assertEquals(400, economy.getBalance(b), 0.001);
        assertInstanceOf(AuctionMenu.class, holder(b));
        assertTrue(slotOf(b, Material.DIAMOND) < 0, "sold listing gone");
    }

    @Test
    void sellCancelAndCollectThroughMenus() throws Exception {
        PlayerMock s = join("Gui", 0);
        s.getInventory().setItemInMainHand(ItemStack.of(Material.GOLDEN_APPLE, 3));
        s.performCommand("ah");
        click(s, "Sell item in hand");
        assertTrue(core.chatInput().submit(s, "2.5k"));
        server.getScheduler().performTicks(1);
        flush();
        String listed = drain(s);
        assertTrue(listed.contains("Listed 3× Golden Apple for $2,500.00"), listed);
        assertInstanceOf(AuctionMenu.class, holder(s));

        click(s, "My listings");
        assertInstanceOf(MyListingsMenu.class, holder(s));
        click(s, slotOf(s, Material.GOLDEN_APPLE), ClickType.LEFT);
        assertInstanceOf(ConfirmMenu.class, holder(s));
        // Fill the inventory so the cancelled item goes to the box.
        for (int i = 0; i < 36; i++) {
            s.getInventory().setItem(i, ItemStack.of(Material.STICK, 64));
        }
        click(s, "Confirm");
        flush();
        assertInstanceOf(MyListingsMenu.class, holder(s));
        assertEquals(1, plugin.auctions().returns(s.getUniqueId()).size());
        s.getInventory().clear();

        click(s, "Back");
        click(s, "Collection box");
        assertInstanceOf(CollectionMenu.class, holder(s));
        click(s, "Claim all");
        flush();
        assertEquals(3, count(s, Material.GOLDEN_APPLE));
        assertTrue(slotNamed(s, "Nothing to collect") >= 0);
    }

    @Test
    void menuItemsCannotBeTaken() throws Exception {
        PlayerMock s = join("Seller", 0);
        list(s, Material.DIAMOND, 1, "10");
        PlayerMock b = join("Thief", 0);
        b.performCommand("ah");
        var event = b.simulateInventoryClick(b.getOpenInventory(), ClickType.SHIFT_LEFT, slotOf(b, Material.DIAMOND));
        assertTrue(event.isCancelled());
        assertTrue(b.getInventory().isEmpty());
        assertTrue(plugin.auctions().activeBy(s.getUniqueId()).size() == 1);
    }

    // ---- Phase 3 ----

    @Test
    void twoBuyersAtOnceOnlyOneGetsTheItem() throws Exception {
        PlayerMock s = join("Seller", 0);
        PlayerMock a = join("Fast", 500);
        PlayerMock b = join("Slow", 500);
        Listing l = list(s, Material.NETHERITE_INGOT, 1, "300");
        var first = plugin.auctions().buy(a, l.id());
        var second = plugin.auctions().buy(b, l.id());
        assertEquals(AuctionResult.BUSY, second.getNow(null), "second buyer is turned away while the sale is stored");
        assertEquals(500, economy.getBalance(b), 0.001, "nothing charged");
        assertEquals(AuctionResult.BOUGHT, await(first));
        assertEquals(1, count(a, Material.NETHERITE_INGOT));
        assertEquals(0, count(b, Material.NETHERITE_INGOT));
        assertEquals(285, economy.getBalance(s), 0.001);

        // A sale made on another server sharing the database: the row is no longer ACTIVE.
        Listing other = list(s, Material.DIAMOND_BLOCK, 1, "100");
        core.database().update("UPDATE " + core.database().table("auction_listings")
                + " SET status = 'SOLD' WHERE id = ?", other.id());
        assertEquals(AuctionResult.NOT_FOUND, await(plugin.auctions().buy(b, other.id())));
        assertEquals(500, economy.getBalance(b), 0.001, "refunded");
        assertEquals(0, count(b, Material.DIAMOND_BLOCK));
        assertTrue(plugin.auctions().get(other.id()).isEmpty(), "dropped from this server's list");
    }

    @Test
    void databaseFailureGivesItemAndFeeBack() throws Exception {
        plugin.settingsFile().set("fees.listing-fee-minimum", 10);
        plugin.settingsFile().save();
        plugin.reload();
        PlayerMock s = join("Unlucky", 50);
        String table = core.database().table("auction_listings");
        core.database().update("ALTER TABLE " + table + " RENAME TO " + table + "_away");
        try {
            s.getInventory().setItemInMainHand(ItemStack.of(Material.TRIDENT));
            var result = await(plugin.auctions().create(s, 100, 0));
            assertEquals(AuctionResult.DATABASE_ERROR, result.result());
            assertEquals(1, count(s, Material.TRIDENT), "item given back");
            assertEquals(50, economy.getBalance(s), 0.001, "fee refunded");
            assertTrue(plugin.auctions().activeBy(s.getUniqueId()).isEmpty());
        } finally {
            core.database().update("ALTER TABLE " + table + "_away RENAME TO " + table);
        }
        s.getInventory().setItemInMainHand(ItemStack.of(Material.TRIDENT));
        assertEquals(AuctionResult.LISTED, await(plugin.auctions().create(s, 100, 0)).result());
        assertEquals(40, economy.getBalance(s), 0.001);
        assertEquals(10, plugin.auctions().activeBy(s.getUniqueId()).getFirst().fee(), 0.001);
    }

    @Test
    void boughtItemThatNoLongerFitsGoesToTheBox() throws Exception {
        PlayerMock s = join("Seller", 0);
        PlayerMock b = join("Hoarder", 100);
        Listing l = list(s, Material.SHULKER_BOX, 1, "50");
        var buying = plugin.auctions().buy(b, l.id());
        // The inventory fills up while the sale is being stored.
        for (int i = 0; i < 36; i++) {
            b.getInventory().setItem(i, ItemStack.of(Material.STICK, 64));
        }
        assertEquals(AuctionResult.BOUGHT, await(buying));
        String boxed = drain(b);
        assertTrue(boxed.contains("is waiting in /ah collect"), boxed);
        assertEquals(1, plugin.auctions().returns(b.getUniqueId()).size());
        b.getInventory().clear();
        int[] r = await(plugin.auctions().claimAll(b));
        assertEquals(1, r[0]);
        assertEquals(1, count(b, Material.SHULKER_BOX));
        flush();
        assertTrue(new ListingRepository(core.database(), plugin.getLogger()).loadOpen().isEmpty());
    }

    @Test
    void categoriesFilterListings() throws Exception {
        PlayerMock s = join("Seller", 0);
        list(s, Material.DIAMOND_SWORD, 1, "100");
        list(s, Material.BREAD, 16, "20");
        list(s, Material.STONE, 64, "5");
        AuctionCategories cats = plugin.auctions().categories();
        assertEquals("weapons", cats.of(ItemStack.of(Material.DIAMOND_SWORD)).orElseThrow().id());
        assertEquals("food", cats.of(ItemStack.of(Material.BREAD)).orElseThrow().id());
        assertEquals("blocks", cats.of(ItemStack.of(Material.STONE)).orElseThrow().id());
        assertEquals("other", cats.of(ItemStack.of(Material.SADDLE)).orElseThrow().id());
        assertEquals(1, plugin.auctions().active(AuctionSort.NEWEST, null, cats.get("food").orElseThrow()).size());

        PlayerMock b = join("Browser", 0);
        b.performCommand("ah");
        click(b, "Category");
        AuctionMenu menu = (AuctionMenu) holder(b);
        assertEquals("weapons", menu.category().id());
        assertTrue(slotOf(b, Material.DIAMOND_SWORD) >= 0 && slotOf(b, Material.BREAD) < 0);
        b.performCommand("ah category food");
        assertTrue(slotOf(b, Material.BREAD) >= 0 && slotOf(b, Material.DIAMOND_SWORD) < 0);
        b.performCommand("ah category nope");
        assertTrue(drain(b).contains("no category called nope"));
    }

    @Test
    void historyAndRecentSales() throws Exception {
        PlayerMock s = join("Trader", 0);
        PlayerMock b = join("Customer", 1000);
        Listing sword = list(s, Material.DIAMOND_SWORD, 1, "200");
        Listing bread = list(s, Material.BREAD, 8, "10");
        Listing gold = list(s, Material.GOLD_INGOT, 4, "40");
        await(plugin.auctions().buy(b, sword.id()));
        s.performCommand("ah cancel " + gold.shortId());
        flush();
        // Closed rows sort by closing time, active ones by creation time; the creation order here is deliberately
        // different from the expected history.
        stamp(sword, 1_000, 5_000);
        stamp(bread, 4_000, 0);
        stamp(gold, 2_000, 6_000);

        List<Listing> history = await(plugin.auctions().history(s.getUniqueId()));
        assertEquals(3, history.size());
        assertEquals(List.of(Listing.Status.CANCELLED, Listing.Status.SOLD, Listing.Status.ACTIVE),
                history.stream().map(Listing::status).toList(), "newest first");

        s.performCommand("ah history");
        HistoryMenu menu = (HistoryMenu) holder(s);
        for (int i = 0; i < 20 && !menu.loaded(); i++) {
            settle();
        }
        assertTrue(menu.loaded());
        String lore = loreOf(top(s).getItem(slotOf(s, Material.DIAMOND_SWORD)));
        assertTrue(lore.contains("Sold to Customer") && lore.contains("You received: $190.00"), lore);
        assertTrue(loreOf(top(s).getItem(slotOf(s, Material.GOLD_INGOT))).contains("Cancelled"));

        b.performCommand("ah history");
        menu = (HistoryMenu) holder(b);
        for (int i = 0; i < 20 && !menu.loaded(); i++) {
            settle();
        }
        assertTrue(loreOf(top(b).getItem(slotOf(b, Material.DIAMOND_SWORD))).contains("Bought from Trader"));
        click(b, "Show");
        menu = (HistoryMenu) holder(b);
        for (int i = 0; i < 20 && !menu.loaded(); i++) {
            settle();
        }
        assertTrue(menu.showsSales());
        assertTrue(slotOf(b, Material.DIAMOND_SWORD) >= 0 && slotOf(b, Material.BREAD) < 0, "only sales");

        assertEquals(1, await(plugin.auctions().recentSales("sword")).size());
        assertEquals(0, await(plugin.auctions().recentSales("bread")).size());
        b.performCommand("ah history Trader");
        assertTrue(drain(b).contains("permission"), "others' history is staff only");
    }

    @Test
    void staffRemoveListings() throws Exception {
        PlayerMock s = join("Rulebreaker", 0);
        Listing a = list(s, Material.TNT, 64, "10");
        Listing b2 = list(s, Material.FLINT_AND_STEEL, 1, "10");
        list(s, Material.LAVA_BUCKET, 1, "10");
        PlayerMock staff = join("Mod", 0);
        staff.setOp(true);
        staff.performCommand("ah admin");
        assertInstanceOf(AuctionMenu.class, holder(staff));
        click(staff, slotOf(staff, Material.TNT), ClickType.LEFT);
        assertInstanceOf(ConfirmMenu.class, holder(staff));
        click(staff, "Confirm");
        flush();
        String staffMsg = drain(staff);
        assertTrue(staffMsg.contains("Removed Rulebreaker's listing of 64× Tnt"), staffMsg);
        assertTrue(drain(s).contains("Staff removed your listing of 64× Tnt"));
        Listing removed = plugin.auctions().get(a.id()).orElseThrow();
        assertEquals(Listing.Status.REMOVED, removed.status());
        assertEquals("Mod", removed.removedBy());

        UUID id = s.getUniqueId();
        s.disconnect();
        settle();
        staff.performCommand("ah purge Rulebreaker spam");
        flush();
        assertTrue(drain(staff).contains("Removed 2 listings of Rulebreaker"));
        assertEquals(3, plugin.auctions().returns(id).size());
        var log = await(core.audit().recent(10, null));
        assertTrue(log.stream().anyMatch(e -> e.action().equals("auction.remove") && e.details().contains("spam")),
                log.toString());

        PlayerMock back = new PlayerMock(server, "Rulebreaker", id);
        server.addPlayer(back);
        settle();
        server.getScheduler().performTicks(45);
        String msg = drain(back);
        assertTrue(msg.contains("Staff removed 2 of your listings while you were away"), msg);
        assertTrue(msg.contains("3 items in your collection box"), msg);
        assertEquals(AuctionResult.NOT_FOUND, await(plugin.auctions().cancel(back, b2.id())), "already removed");
    }

    private static String loreOf(ItemStack item) {
        StringBuilder sb = new StringBuilder();
        if (item != null && item.getItemMeta() != null && item.getItemMeta().lore() != null) {
            item.getItemMeta().lore().forEach(c -> sb.append(TextFormatter.plain(c)).append('\n'));
        }
        return sb.toString();
    }
}
