package dev.nexus.store;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.store.menu.CategoryMenu;
import dev.nexus.store.menu.HistoryMenu;
import dev.nexus.store.menu.ProductEditorMenu;
import dev.nexus.store.menu.StoreMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusStoreTest {

    private ServerMock server;
    private NexusCore core;
    private NexusStore plugin;
    private TestCoins coins;
    private final List<String> ran = new ArrayList<>();

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        coins = new TestCoins();
        Plugin owner = MockBukkit.createMockPlugin("TestCoins");
        core.economy().currencies().register(owner, coins);
        for (String name : List.of("perms", "crate")) {
            server.getCommandMap().register("test", new Command(name) {
                @Override
                public boolean execute(CommandSender sender, String label, String[] args) {
                    ran.add(label + " " + String.join(" ", args));
                    return true;
                }
            });
        }
        plugin = MockBukkit.load(NexusStore.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    private PlayerMock join(String name, double balance) throws Exception {
        PlayerMock p = server.addPlayer(name);
        settle();
        // the purchase counts are read in the background after joining
        for (int i = 0; i < 50 && !plugin.store().purchases().loaded(p.getUniqueId()); i++) {
            Thread.sleep(20);
            server.getScheduler().performTicks(1);
        }
        coins.balances.put(p.getUniqueId(), balance);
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
        return p.getOpenInventory().getTopInventory();
    }

    private static InventoryHolder holder(PlayerMock p) {
        Inventory inv = top(p);
        return inv == null ? null : inv.getHolder();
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

    private void click(PlayerMock p, String itemName) {
        int slot = slotNamed(p, itemName);
        assertTrue(slot >= 0, "a button named '" + itemName + "' exists");
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, slot);
        server.getScheduler().performTicks(1);
    }

    private Product product(String category, String id) {
        return plugin.store().catalog().find(category, id).orElseThrow();
    }

    @Test
    void loadsTheSampleCatalogue() {
        assertEquals(2, plugin.store().catalog().categories().size());
        assertEquals(2, plugin.store().catalog().productCount());
        Product vip = product("ranks", "vip");
        assertEquals(500, vip.price());
        assertEquals(1, vip.limit());
        assertEquals(List.of("perms user {player} parent add vip"), vip.commands());
    }

    @Test
    void buyingTakesCoinsRunsTheCommandAndCountsTheLimit() throws Exception {
        PlayerMock p = join("Alex", 800);
        Product vip = product("ranks", "vip");
        assertEquals(StoreService.Result.BOUGHT, plugin.store().buy(p, vip));
        assertEquals(300, coins.balances.get(p.getUniqueId()));
        assertEquals(List.of("perms user Alex parent add vip"), ran);
        assertEquals(StoreService.Result.LIMIT, plugin.store().buy(p, vip));
        assertEquals(300, coins.balances.get(p.getUniqueId()));
        assertEquals(1, ran.size());
    }

    @Test
    void notEnoughCoinsChargesNothing() throws Exception {
        PlayerMock p = join("Bo", 100);
        assertEquals(StoreService.Result.NOT_ENOUGH, plugin.store().buy(p, product("ranks", "vip")));
        assertEquals(100, coins.balances.get(p.getUniqueId()));
        assertTrue(ran.isEmpty());
    }

    @Test
    void aClosedCurrencyClosesTheStore() throws Exception {
        PlayerMock p = join("Cy", 800);
        coins.available = false;
        assertEquals(StoreService.Result.NO_CURRENCY, plugin.store().buy(p, product("ranks", "vip")));
        assertEquals(800, coins.balances.get(p.getUniqueId()));
    }

    @Test
    void productsWithAPermissionAreRefusedWithoutIt() throws Exception {
        assertTrue(plugin.editor().setPermission("ranks", "vip", "store.test.vip"));
        PlayerMock p = join("Di", 800);
        assertFalse(plugin.store().canSee(p, product("ranks", "vip")));
        assertEquals(StoreService.Result.NO_PERMISSION, plugin.store().buy(p, product("ranks", "vip")));
        p.addAttachment(plugin, "store.test.vip", true);
        assertEquals(StoreService.Result.BOUGHT, plugin.store().buy(p, product("ranks", "vip")));
    }

    @Test
    void itemProductsNeedRoomAndGiveTheItem() throws Exception {
        PlayerMock p = join("Ed", 1000);
        ItemStack hand = new ItemStack(Material.DIAMOND, 5);
        assertTrue(plugin.editor().addProduct("keys", "gems", hand, true, 40));
        Product gems = product("keys", "gems");
        assertEquals(Material.DIAMOND, gems.item().getType());
        assertEquals(5, gems.amount());
        for (int i = 0; i < 36; i++) {
            p.getInventory().setItem(i, new ItemStack(Material.DIRT, 64));
        }
        assertEquals(StoreService.Result.INVENTORY_FULL, plugin.store().buy(p, gems));
        assertEquals(1000, coins.balances.get(p.getUniqueId()));
        p.getInventory().clear();
        assertEquals(StoreService.Result.BOUGHT, plugin.store().buy(p, gems));
        assertEquals(5, p.getInventory().all(Material.DIAMOND).values().stream().mapToInt(ItemStack::getAmount).sum());
        assertEquals(960, coins.balances.get(p.getUniqueId()));
    }

    @Test
    void theEditorSavesToStoreYmlAndSurvivesAReload() throws Exception {
        var editor = plugin.editor();
        assertTrue(editor.addCategory("cosmetics", Material.PAINTING));
        assertFalse(editor.addCategory("cosmetics", null), "duplicate id");
        assertFalse(editor.addCategory("Bad Id!", null));
        assertTrue(editor.addProduct("cosmetics", "hat", null, false, 75));
        assertTrue(editor.setPrice("cosmetics", "hat", 90));
        assertTrue(editor.setName("cosmetics", "hat", "<#FFB86B>Top hat"));
        assertTrue(editor.setLimit("cosmetics", "hat", 2));
        assertTrue(editor.addLine("cosmetics", "hat", "commands", "cosmetic give {player} hat"));
        assertTrue(editor.addLine("cosmetics", "hat", "description", "<gray>A tall hat"));
        assertFalse(editor.setPrice("cosmetics", "hat", -5));
        assertFalse(editor.setPrice("cosmetics", "nothing", 5));
        plugin.reload();
        Product hat = product("cosmetics", "hat");
        assertEquals(90, hat.price());
        assertEquals(2, hat.limit());
        assertEquals(List.of("cosmetic give {player} hat"), hat.commands());
        assertTrue(editor.removeProduct("cosmetics", "hat"));
        assertTrue(plugin.store().catalog().find("cosmetics", "hat").isEmpty());
        assertTrue(editor.removeCategory("cosmetics"));
        assertEquals(2, plugin.store().catalog().categories().size());
    }

    @Test
    void theMenuFlowBuysAfterConfirming() throws Exception {
        PlayerMock p = join("Fay", 800);
        p.performCommand("store");
        server.getScheduler().performTicks(1);
        assertInstanceOf(StoreMenu.class, holder(p));
        click(p, "Ranks");
        assertInstanceOf(CategoryMenu.class, holder(p));
        click(p, "VIP");
        click(p, "Confirm");
        assertEquals(300, coins.balances.get(p.getUniqueId()));
        assertTrue(drain(p).contains("You bought VIP"));
        assertEquals(1, ran.size());
        // the same product is now maxed out and costs nothing more
        assertInstanceOf(CategoryMenu.class, holder(p));
    }

    @Test
    void historyListsPurchases() throws Exception {
        PlayerMock p = join("Gil", 800);
        assertEquals(StoreService.Result.BOUGHT, plugin.store().buy(p, product("ranks", "vip")));
        settle();
        HistoryMenu.open(plugin, p, null);
        for (int i = 0; i < 50 && !(holder(p) instanceof HistoryMenu); i++) {
            Thread.sleep(20);
            server.getScheduler().performTicks(1);
        }
        assertInstanceOf(HistoryMenu.class, holder(p));
        assertTrue(slotNamed(p, "VIP") >= 0);
    }

    @Test
    void theEditorMenuChangesAProductThroughChatPrompts() throws Exception {
        PlayerMock admin = join("Hal", 0);
        admin.addAttachment(plugin, StoreEditor.PERMISSION, true);
        new ProductEditorMenu(plugin, product("ranks", "vip")).open(admin);
        click(admin, "Price");
        assertTrue(core.chatInput().submit(admin, "650"));
        server.getScheduler().performTicks(2);
        assertEquals(650, product("ranks", "vip").price());
        click(admin, "Purchase limit");
        assertTrue(core.chatInput().submit(admin, "3"));
        server.getScheduler().performTicks(2);
        assertEquals(3, product("ranks", "vip").limit());
        click(admin, "Commands");
        assertTrue(core.chatInput().submit(admin, "say welcome {player}"));
        server.getScheduler().performTicks(2);
        assertEquals(2, product("ranks", "vip").commands().size());
        click(admin, "Price");
        assertTrue(core.chatInput().submit(admin, "free please"));
        server.getScheduler().performTicks(2);
        assertEquals(650, product("ranks", "vip").price(), "an invalid price changes nothing");
    }

    @Test
    void coinsCommandsGiveTakeAndShowBalances() throws Exception {
        PlayerMock p = join("Ida", 50);
        PlayerMock admin = join("Jo", 0);
        admin.addAttachment(plugin, "nexusstore.admin.coins", true);
        admin.performCommand("coins give Ida 200");
        assertEquals(250, coins.balances.get(p.getUniqueId()));
        admin.performCommand("coins take Ida 30");
        assertEquals(220, coins.balances.get(p.getUniqueId()));
        admin.performCommand("coins set Ida 10");
        assertEquals(10, coins.balances.get(p.getUniqueId()));
        admin.performCommand("coins take Ida 999");
        assertEquals(10, coins.balances.get(p.getUniqueId()));
        drain(p);
        p.performCommand("coins");
        assertTrue(drain(p).contains("10 coins"));
        // a player without the admin permission cannot hand out coins
        p.performCommand("coins give Ida 500");
        assertEquals(10, coins.balances.get(p.getUniqueId()));
    }

    @Test
    void purchasesSurviveARestart() throws Exception {
        PlayerMock p = join("Kit", 800);
        assertEquals(StoreService.Result.BOUGHT, plugin.store().buy(p, product("ranks", "vip")));
        settle();
        plugin.store().purchases().forget(p.getUniqueId());
        assertEquals(0, plugin.store().purchases().bought(p.getUniqueId(), "ranks:vip"));
        plugin.store().purchases().load(p.getUniqueId()).get();
        assertEquals(1, plugin.store().purchases().bought(p.getUniqueId(), "ranks:vip"));
        assertNotNull(plugin.store().purchases().recent(p.getUniqueId(), 5).get().getFirst());
    }

    @Test
    void limitsHoldWithThePurchaseLogOff() throws Exception {
        PlayerMock p = join("Quiet", 2000);
        plugin.store().update(plugin.store().catalog(), plugin.messages(), "coins", false, true);
        assertEquals(StoreService.Result.BOUGHT, plugin.store().buy(p, product("ranks", "vip")));
        settle();
        plugin.store().purchases().forget(p.getUniqueId());
        plugin.store().purchases().load(p.getUniqueId()).get();
        assertEquals(1, plugin.store().purchases().bought(p.getUniqueId(), "ranks:vip"));
        assertEquals(StoreService.Result.LIMIT, plugin.store().buy(p, product("ranks", "vip")));
        assertTrue(plugin.store().purchases().recent(p.getUniqueId(), 5).get().isEmpty(), "nothing is logged");
    }
}
