package dev.nexus.shop;

import dev.nexus.core.NexusCore;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.util.InventoryUtil;
import dev.nexus.shop.menu.CategoryMenu;
import dev.nexus.shop.menu.ShopMenu;
import dev.nexus.shop.menu.TransactionMenu;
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
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusShopTest {

    private ServerMock server;
    private NexusCore core;
    private NexusShop plugin;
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
        plugin = MockBukkit.load(NexusShop.class);
        // Prices move with trading by default; these tests are about the listed prices (dynamic pricing has its own tests).
        plugin.settingsFile().set("dynamic-pricing.enabled", false);
        plugin.settingsFile().save();
        plugin.reload();
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private PlayerMock join(String name, double money) throws Exception {
        PlayerMock p = server.addPlayer(name);
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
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

    private void click(PlayerMock p, int slot, ClickType type) {
        assertTrue(slot >= 0, "slot exists");
        p.simulateInventoryClick(p.getOpenInventory(), type, slot);
        server.getScheduler().performTicks(1);
    }

    private void click(PlayerMock p, String itemName) {
        click(p, slotNamed(p, itemName), ClickType.LEFT);
    }

    private ShopItem item(String category, String id) {
        return plugin.shop().catalog().find(category, id).orElseThrow();
    }

    private int count(PlayerMock p, Material m) {
        return InventoryUtil.count(p.getInventory(), ItemStack.of(m));
    }

    @Test
    void loadsCatalogAndRegisters() {
        ShopCatalog catalog = plugin.shop().catalog();
        assertEquals(List.of("blocks", "minerals", "farming", "drops", "special"),
                catalog.categories().stream().map(ShopCategory::id).toList());
        assertEquals(16, item("blocks", "stone").unit());
        assertFalse(item("minerals", "netherite").canBuy());
        assertEquals("Starter Pickaxe", item("special", "starter_pick").displayName());
        for (String cmd : List.of("shop", "sell", "worth", "market", "price")) {
            assertNotNull(server.getCommandMap().getCommand(cmd), cmd);
        }
        assertTrue(core.modules().get("shop").isPresent());
    }

    @Test
    void buyAndSellWithLimits() throws Exception {
        PlayerMock p = join("Buyer", 300);
        Transaction t = plugin.shop().buy(p, item("minerals", "diamond"), 1);
        assertEquals(ShopResult.BOUGHT, t.result());
        assertEquals(1, count(p, Material.DIAMOND));
        assertEquals(50.0, economy.getBalance(p), 0.001);

        assertEquals(ShopResult.NOT_ENOUGH_MONEY, plugin.shop().buy(p, item("minerals", "diamond"), 1).result());
        assertEquals(1, count(p, Material.DIAMOND), "nothing given without money");

        assertEquals(ShopResult.BOUGHT, plugin.shop().buy(p, item("blocks", "cobblestone"), 2).result());
        assertEquals(32, count(p, Material.COBBLESTONE));
        assertEquals(34.0, economy.getBalance(p), 0.001);

        assertEquals(ShopResult.CANNOT_BUY, plugin.shop().buy(p, item("minerals", "netherite"), 1).result());
        assertEquals(ShopResult.INVALID_AMOUNT, plugin.shop().buy(p, item("blocks", "dirt"), 0).result());

        // Sell: units of 16 cobble; 32 owned -> 2 units.
        assertEquals(ShopResult.NOT_ENOUGH_ITEMS, plugin.shop().sell(p, item("blocks", "cobblestone"), 3).result());
        assertEquals(32, count(p, Material.COBBLESTONE), "nothing taken when short");
        Transaction sold = plugin.shop().sell(p, item("blocks", "cobblestone"), 2);
        assertEquals(ShopResult.SOLD, sold.result());
        assertEquals(4.0, sold.money(), 0.001);
        assertEquals(0, count(p, Material.COBBLESTONE));
        assertEquals(38.0, economy.getBalance(p), 0.001);
        assertEquals(ShopResult.CANNOT_SELL, plugin.shop().sell(p, item("blocks", "glass"), 1).result());
    }

    @Test
    void inventoryFullAndNoEconomy() throws Exception {
        PlayerMock p = join("Full", 10_000);
        for (int i = 0; i < 36; i++) {
            p.getInventory().setItem(i, ItemStack.of(Material.STICK, 64));
        }
        assertEquals(ShopResult.INVENTORY_FULL, plugin.shop().buy(p, item("minerals", "diamond"), 1).result());
        assertEquals(10_000, economy.getBalance(p), 0.001, "not charged");

        core.economy().setProvider(null);
        core.economy().refresh(server);
        p.getInventory().clear();
        assertEquals(ShopResult.ECONOMY_UNAVAILABLE, plugin.shop().buy(p, item("minerals", "diamond"), 1).result());
        p.getInventory().addItem(ItemStack.of(Material.DIAMOND, 3));
        assertEquals(ShopResult.ECONOMY_UNAVAILABLE, plugin.shop().sell(p, item("minerals", "diamond"), 1).result());
        assertEquals(3, count(p, Material.DIAMOND), "items kept");
    }

    @Test
    void customItemsMatchExactly() throws Exception {
        PlayerMock p = join("Picky", 1000);
        assertEquals(ShopResult.BOUGHT, plugin.shop().buy(p, item("special", "starter_pick"), 1).result());
        ItemStack given = p.getInventory().getItem(0);
        assertEquals(Material.IRON_PICKAXE, given.getType());
        assertEquals("Starter Pickaxe", name(given));
        // A renamed diamond is not the shop's diamond.
        ItemStack fake = ItemStack.of(Material.DIAMOND, 5);
        fake.editMeta(m -> m.displayName(Component.text("Shiny")));
        assertTrue(plugin.shop().catalog().sellableFor(fake).isEmpty());
        assertTrue(plugin.shop().catalog().sellableFor(ItemStack.of(Material.DIAMOND)).isPresent());
    }

    @Test
    void sellCommandsAndWorth() throws Exception {
        PlayerMock p = join("Seller", 0);
        p.getInventory().setItemInMainHand(ItemStack.of(Material.DIAMOND, 3));
        p.performCommand("worth");
        assertTrue(drain(p).contains("3× Diamond sells for $180.00"));
        p.performCommand("sell");
        assertTrue(drain(p).contains("Sold 3× Diamond for $180.00"));
        assertEquals(180, economy.getBalance(p), 0.001);
        assertEquals(Material.AIR, p.getInventory().getItemInMainHand().getType());

        p.performCommand("sell hand");
        assertTrue(drain(p).contains("nothing the shop buys"));
        p.getInventory().setItemInMainHand(ItemStack.of(Material.COBBLESTONE, 10));
        p.performCommand("sell hand");
        assertTrue(drain(p).contains("units of 16"), "less than one unit");

        p.getInventory().addItem(ItemStack.of(Material.COBBLESTONE, 30), ItemStack.of(Material.WHEAT, 20),
                ItemStack.of(Material.STICK, 5));
        p.performCommand("sell all");
        String out = drain(p);
        assertTrue(out.contains("Sold 48 items (2 kinds) for $12.00"), out); // 32 cobble (2 units x $2) + 16 wheat (1 unit x $8)
        assertEquals(8, count(p, Material.COBBLESTONE));
        assertEquals(4, count(p, Material.WHEAT));
        assertEquals(5, count(p, Material.STICK));
        assertEquals("$0.00", core.placeholders().resolve(p, "shop_worth_hand"), "8 cobble in hand is less than a unit");

        // Transactions are logged.
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        int rows = core.database().selectOne("SELECT COUNT(*) FROM " + core.database().table("shop_log"),
                rs -> rs.getInt(1)).orElse(0);
        assertEquals(3, rows);
    }

    @Test
    void consoleHelpListAndTabCompletion() throws Exception {
        ConsoleCommandSenderMock console = server.getConsoleSender();
        server.dispatchCommand(console, "shop");
        assertTrue(drain(console).contains("NexusShop - commands"));
        server.dispatchCommand(console, "shop list");
        assertTrue(drain(console).contains("Ores & Minerals (minerals, 11 items)"));
        server.dispatchCommand(console, "sell");
        assertTrue(drain(console).contains("Only players"));
        PlayerMock p = join("Tab", 0);
        Command shop = server.getCommandMap().getCommand("shop");
        assertEquals(List.of("farming"), shop.tabComplete(p, "shop", new String[]{"fa"}));
        assertFalse(shop.tabComplete(p, "shop", new String[]{""}).contains("reload"));
        p.performCommand("shop nope");
        assertTrue(drain(p).contains("No shop category called nope"));
    }

    @Test
    void menuFlowBuySellAndSellAll() throws Exception {
        PlayerMock p = join("Gui", 1000);
        p.performCommand("shop");
        assertInstanceOf(ShopMenu.class, holder(p));
        assertTrue(name(top(p).getItem(22)).contains("Ores & Minerals"), "category at its configured slot");
        click(p, 22, ClickType.LEFT);
        assertInstanceOf(CategoryMenu.class, holder(p));
        click(p, slotNamed(p, "Iron Ingot"), ClickType.LEFT);
        assertInstanceOf(TransactionMenu.class, holder(p));
        click(p, "+1 unit");
        assertEquals(2, ((TransactionMenu) holder(p)).units());
        click(p, "-64 units");
        assertEquals(1, ((TransactionMenu) holder(p)).units(), "never below 1");
        click(p, "+16 units");
        click(p, "-16 units");
        click(p, "+1 unit");
        click(p, "Buy 16");
        assertEquals(16, count(p, Material.IRON_INGOT));
        assertEquals(840, economy.getBalance(p), 0.001);
        click(p, "Sell 16");
        assertEquals(0, count(p, Material.IRON_INGOT));
        assertEquals(888, economy.getBalance(p), 0.001);

        // Items that can't be bought have no buy button.
        click(p, "Back");
        click(p, slotNamed(p, "Netherite Ingot"), ClickType.LEFT);
        assertTrue(slotNamed(p, "Buy") < 0);
        assertTrue(slotNamed(p, "Sell 1") >= 0);

        // Right-click quick sell in the category menu.
        click(p, "Back");
        p.getInventory().addItem(ItemStack.of(Material.EMERALD, 3));
        click(p, slotNamed(p, "Emerald"), ClickType.RIGHT);
        assertEquals(2, count(p, Material.EMERALD));
        click(p, slotNamed(p, "Emerald"), ClickType.SHIFT_RIGHT);
        assertEquals(0, count(p, Material.EMERALD));

        // Sell all from the main menu with confirmation.
        click(p, "Back");
        assertInstanceOf(ShopMenu.class, holder(p));
        p.getInventory().addItem(ItemStack.of(Material.BONE, 16));
        click(p, "Sell all");
        assertInstanceOf(ConfirmMenu.class, holder(p));
        click(p, "Cancel");
        assertEquals(16, count(p, Material.BONE));
        click(p, "Sell all");
        click(p, "Confirm");
        assertEquals(0, count(p, Material.BONE));
        assertInstanceOf(ShopMenu.class, holder(p));
    }

    @Test
    void categoryPermissionAndReload() throws Exception {
        plugin.saveResource("shop.yml", true);
        var file = core.configs().load(plugin, "shop.yml");
        file.set("categories.special.permission", "shop.vip");
        file.set("categories.blocks.items.broken.material", "NOT_A_BLOCK");
        file.save();
        PlayerMock op = join("Admin", 0);
        op.setOp(true);
        op.performCommand("shop reload");
        assertTrue(drain(op).contains("5 categories, 49 items"), "invalid item skipped");
        PlayerMock p = join("Plain", 100_000);
        p.performCommand("shop special");
        assertTrue(drain(p).contains("No shop category called special"));
        assertEquals(ShopResult.NO_PERMISSION, plugin.shop().buy(p, item("special", "elytra"), 1).result());
        p.performCommand("shop");
        assertTrue(slotNamed(p, "Special") < 0, "hidden category");
        p.addAttachment(plugin, "shop.vip", true);
        assertEquals(ShopResult.BOUGHT, plugin.shop().buy(p, item("special", "elytra"), 1).result());
    }

    @Test
    void menuItemsCannotBeTaken() throws Exception {
        PlayerMock p = join("Thief", 0);
        p.performCommand("shop minerals");
        var event = p.simulateInventoryClick(p.getOpenInventory(), ClickType.SHIFT_LEFT, slotNamed(p, "Diamond"));
        assertTrue(event.isCancelled());
        assertTrue(p.getInventory().isEmpty());
    }

    @Test
    void adminEditorAddsEditsAndRemovesItems() throws Exception {
        PlayerMock admin = join("Admin", 10_000);
        admin.setOp(true);
        admin.performCommand("shop addcategory tools DIAMOND_PICKAXE");
        assertTrue(plugin.shop().catalog().category("tools").isPresent());
        assertEquals(Material.DIAMOND_PICKAXE, plugin.shop().catalog().category("tools").get().icon());

        // A named item is stored exactly and only matches the same named item.
        ItemStack sword = new ItemStack(Material.DIAMOND_SWORD);
        var meta = sword.getItemMeta();
        meta.displayName(Component.text("Excalibur"));
        sword.setItemMeta(meta);
        admin.getInventory().setItemInMainHand(sword);
        admin.performCommand("shop additem tools excalibur 500 off");
        ShopItem item = plugin.shop().catalog().find("tools", "excalibur").orElseThrow();
        assertEquals(500, item.buyPrice(), 0.001);
        assertFalse(item.canSell());
        assertTrue(item.matches(sword));
        assertFalse(item.matches(new ItemStack(Material.DIAMOND_SWORD)));
        assertTrue(plugin.shopFile().raw().isString("categories.tools.items.excalibur.serialized"));

        admin.performCommand("shop setprice tools excalibur 450 100");
        item = plugin.shop().catalog().find("tools", "excalibur").orElseThrow();
        assertEquals(450, item.buyPrice(), 0.001);
        assertEquals(100, item.sellPrice(), 0.001);
        admin.performCommand("shop setprice tools excalibur off off");
        assertTrue(drain(admin).contains("That didn't work"), "an item needs at least one price");

        // Editor menus: open the item, change units and the buy price through chat.
        new CategoryMenu(plugin, admin, "tools", true).open(admin);
        admin.simulateInventoryClick(admin.getOpenInventory(), ClickType.LEFT, 10);
        InventoryHolder holder = admin.getOpenInventory().getTopInventory().getHolder();
        assertInstanceOf(dev.nexus.shop.menu.ItemEditorMenu.class, holder);
        admin.simulateInventoryClick(admin.getOpenInventory(), ClickType.LEFT, 13);
        assertEquals(2, plugin.shop().catalog().find("tools", "excalibur").orElseThrow().unit());
        admin.simulateInventoryClick(admin.getOpenInventory(), ClickType.LEFT, 10);
        assertTrue(core.chatInput().submit(admin, "275.5"));
        server.getScheduler().performTicks(2);
        assertEquals(275.5, plugin.shop().catalog().find("tools", "excalibur").orElseThrow().buyPrice(), 0.001);
        assertInstanceOf(dev.nexus.shop.menu.ItemEditorMenu.class, admin.getOpenInventory().getTopInventory().getHolder());

        // "Add held item" asks for both prices in chat.
        admin.getInventory().setItemInMainHand(new ItemStack(Material.SHEARS));
        new CategoryMenu(plugin, admin, "tools", true).open(admin);
        admin.simulateInventoryClick(admin.getOpenInventory(), ClickType.LEFT, 49);
        assertTrue(core.chatInput().submit(admin, "40"));
        server.getScheduler().performTicks(2);
        assertTrue(core.chatInput().submit(admin, "off"));
        server.getScheduler().performTicks(2);
        ShopItem shears = plugin.shop().catalog().find("tools", "shears").orElseThrow();
        assertEquals(40, shears.buyPrice(), 0.001);
        assertTrue(plugin.shopFile().raw().isString("categories.tools.items.shears.material"));

        // Removing a bundled item survives a reload.
        admin.performCommand("shop removeitem blocks dirt");
        plugin.reload();
        assertTrue(plugin.shop().catalog().find("blocks", "dirt").isEmpty());
        assertTrue(plugin.shop().catalog().find("tools", "excalibur").isPresent());

        // Regular players can't use the editor.
        PlayerMock bob = join("Bob", 0);
        bob.performCommand("shop editor");
        assertFalse(admin.equals(bob));
        var top = bob.getOpenInventory().getTopInventory();
        assertTrue(top == null || !(top.getHolder() instanceof ShopMenu));
    }

    // ---- Phase 3: stock, limits, confirmation, log ----

    private void settle() throws Exception {
        for (int i = 0; i < 3; i++) {
            org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(2);
        }
    }

    @Test
    void stockAndPerPlayerLimits() throws Exception {
        ShopItem totem = item("special", "totem");
        assertEquals(10, totem.stock().amount());
        assertEquals(2, totem.stock().perPlayerBuy());
        PlayerMock a = join("Alice", 100_000);
        PlayerMock b = join("Bob", 100_000);
        settle();
        assertEquals(ShopResult.BOUGHT, plugin.shop().buy(a, totem, 2).result());
        assertEquals(8, plugin.shop().stock().remaining(totem));
        Transaction over = plugin.shop().buy(a, totem, 1);
        assertEquals(ShopResult.BUY_LIMIT, over.result());
        plugin.shop().report(a, over);
        assertTrue(drain(a).contains("You can buy 0 more units of Totem Of Undying until the restock in"));
        assertEquals(2, count(a, Material.TOTEM_OF_UNDYING));
        assertEquals(90_000, economy.getBalance(a), 0.001, "nothing charged for the refused one");

        // Bob is not limited by Alice's purchases, only by the stock.
        assertEquals(ShopResult.BOUGHT, plugin.shop().buy(b, totem, 2).result());
        for (int i = 0; i < 3; i++) {
            PlayerMock p = join("Extra" + i, 100_000);
            settle();
            assertEquals(ShopResult.BOUGHT, plugin.shop().buy(p, totem, 2).result());
        }
        assertEquals(0, plugin.shop().stock().remaining(totem));
        PlayerMock late = join("Late", 100_000);
        settle();
        assertEquals(ShopResult.OUT_OF_STOCK, plugin.shop().buy(late, totem, 1).result());

        // Stored: a new stock service (restart) reads the same numbers.
        settle();
        StockService reloaded = new StockService(plugin, core.database());
        settle();
        assertEquals(0, reloaded.remaining(totem));
        assertEquals(0, reloaded.personalBuyLeft(a, totem));

        // Staff restock.
        late.setOp(true);
        late.performCommand("shop restock special totem");
        assertTrue(drain(late).contains("Restocked 1 items"));
        assertEquals(10, plugin.shop().stock().remaining(totem));
        assertEquals(ShopResult.BOUGHT, plugin.shop().buy(late, totem, 1).result());
        assertEquals(9, plugin.shop().stock().remaining(totem));
    }

    @Test
    void stockResetsInTheNextPeriod() {
        StockRule daily = new StockRule(5, 86_400_000L, 1, -1, false);
        long now = System.currentTimeMillis();
        long p = StockService.period(daily, now);
        assertEquals(p + 1, StockService.period(daily, now + 86_400_000L));
        assertEquals(0, StockService.period(new StockRule(5, 0, -1, -1, false), now), "never restocks");
        ShopItem totem = item("special", "totem");
        long until = plugin.shop().stock().untilRestock(totem, now);
        assertTrue(until > 0 && until <= 86_400_000L, String.valueOf(until));
    }

    @Test
    void sellLimitCapsSellAll() throws Exception {
        PlayerMock p = join("Miner", 0);
        settle();
        p.getInventory().addItem(ItemStack.of(Material.NETHERITE_INGOT, 20));
        var preview = plugin.shop().previewSellAll(p);
        assertEquals(16, preview.get(item("minerals", "netherite")), "capped at the per-player sell limit");
        plugin.shop().reportSellAll(p, plugin.shop().sellAll(p));
        assertEquals(4, count(p, Material.NETHERITE_INGOT));
        assertEquals(16 * 900, economy.getBalance(p), 0.001);
        assertEquals(ShopResult.SELL_LIMIT, plugin.shop().sell(p, item("minerals", "netherite"), 1).result());
    }

    @Test
    void bigPurchasesAskForConfirmation() throws Exception {
        PlayerMock p = join("Rich", 100_000);
        settle();
        new TransactionMenu(plugin, p, item("special", "totem")).open(p);
        click(p, "Buy");
        assertInstanceOf(ConfirmMenu.class, holder(p), "5000 is above confirm.buy-above (1000)");
        assertEquals(0, count(p, Material.TOTEM_OF_UNDYING));
        click(p, "Confirm");
        assertEquals(1, count(p, Material.TOTEM_OF_UNDYING));
        assertInstanceOf(TransactionMenu.class, holder(p));
        // Cheap items are bought straight away.
        new TransactionMenu(plugin, p, item("blocks", "stone")).open(p);
        click(p, "Buy");
        assertInstanceOf(TransactionMenu.class, holder(p));
        assertEquals(16, count(p, Material.STONE));
    }

    @Test
    void editorSetsStockAndLogShowsTransactions() throws Exception {
        PlayerMock admin = join("Admin", 10_000);
        admin.setOp(true);
        settle();
        ShopItem saddle = item("special", "saddle");
        assertEquals(null, saddle.stock());
        new dev.nexus.shop.menu.ItemEditorMenu(plugin, saddle).open(admin);
        click(admin, "Stock:");
        assertTrue(core.chatInput().submit(admin, "4"));
        server.getScheduler().performTicks(2);
        click(admin, "Buy limit per player");
        assertTrue(core.chatInput().submit(admin, "1"));
        server.getScheduler().performTicks(2);
        click(admin, "Restock every");
        assertTrue(core.chatInput().submit(admin, "12h"));
        server.getScheduler().performTicks(2);
        saddle = item("special", "saddle");
        assertEquals(new StockRule(4, 43_200_000L, 1, -1, false), saddle.stock());
        assertTrue(plugin.shopFile().raw().getString("categories.special.items.saddle.stock.restock").equals("12h"));

        assertEquals(ShopResult.BOUGHT, plugin.shop().buy(admin, saddle, 1).result());
        assertEquals(ShopResult.BUY_LIMIT, plugin.shop().buy(admin, saddle, 1).result());
        admin.performCommand("shop log Admin");
        settle();
        String log = drain(admin);
        assertTrue(log.contains("Last 1 shop transactions of Admin") && log.contains("Admin bought 1× Saddle for $300.00"), log);

        // Turning the limits off removes the stock section.
        new dev.nexus.shop.menu.ItemEditorMenu(plugin, saddle).open(admin);
        click(admin, "Stock:");
        assertTrue(core.chatInput().submit(admin, "off"));
        server.getScheduler().performTicks(2);
        click(admin, "Buy limit per player");
        assertTrue(core.chatInput().submit(admin, "off"));
        server.getScheduler().performTicks(2);
        assertEquals(null, item("special", "saddle").stock());
    }

    private List<ShopItem> listedItems(PlayerMock p, String category) {
        List<ShopItem> out = new java.util.ArrayList<>();
        for (int row = 1; row <= 4; row++) {
            for (int col = 1; col <= 7; col++) {
                ItemStack shown = top(p).getItem(row * 9 + col);
                for (ShopItem it : plugin.shop().catalog().category(category).orElseThrow().items()) {
                    if (shown != null && shown.getType() == it.item().getType()) {
                        out.add(it);
                    }
                }
            }
        }
        return out;
    }

    @Test
    void categorySortAndAffordableFilter() throws Exception {
        PlayerMock p = join("Sorter", 100);
        new CategoryMenu(plugin, p, "minerals").open(p);
        List<ShopItem> shopOrder = listedItems(p, "minerals");
        assertFalse(shopOrder.isEmpty());
        click(p, "Sort:");
        List<String> names = listedItems(p, "minerals").stream().map(i -> i.displayName().toLowerCase()).toList();
        assertEquals(names.stream().sorted().toList(), names, "second order is by name");
        click(p, "Sort:");
        List<ShopItem> cheap = listedItems(p, "minerals").stream().filter(ShopItem::canBuy).toList();
        for (int i = 1; i < cheap.size(); i++) {
            assertTrue(plugin.shop().buyPrice(cheap.get(i - 1)) / cheap.get(i - 1).unit()
                    <= plugin.shop().buyPrice(cheap.get(i)) / cheap.get(i).unit(), "cheapest first");
        }
        click(p, "Affordable only");
        List<ShopItem> affordable = listedItems(p, "minerals");
        assertFalse(affordable.isEmpty());
        assertTrue(affordable.size() < shopOrder.size(), "100 coins do not buy everything");
        assertTrue(affordable.stream().allMatch(i -> i.canBuy() && plugin.shop().buyPrice(i) <= 100));
        click(p, "Affordable only");
        assertEquals(shopOrder.size(), listedItems(p, "minerals").size());
    }
}
