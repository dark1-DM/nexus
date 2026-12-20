package dev.nexus.shop;

import dev.nexus.core.NexusCore;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The shipped shop settings: prices fall while players keep selling the same item, and valuable items have a daily cap. */
class ShopSellPressureTest {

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
        plugin = MockBukkit.load(NexusShop.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private PlayerMock join() throws Exception {
        PlayerMock p = server.addPlayer("Seller");
        assertTrue(core.database().awaitQueued(5000));
        server.getScheduler().performTicks(2);
        return p;
    }

    private ShopItem item(String category, String id) {
        return plugin.shop().catalog().find(category, id).orElseThrow();
    }

    @Test
    void dynamicPricingIsOnByDefault() {
        assertTrue(plugin.shop().prices().settings().enabled());
    }

    @Test
    void sellingTheSameItemAgainPaysLess() throws Exception {
        PlayerMock p = join();
        p.getInventory().addItem(new ItemStack(Material.IRON_INGOT, 64));
        double first = plugin.shop().sell(p, item("minerals", "iron"), 4).money();
        double second = plugin.shop().sell(p, item("minerals", "iron"), 4).money();
        assertEquals(96.0, first, 0.001, "four units at the listed price");
        assertTrue(second < first, "demand pushed the price down: " + second + " vs " + first);
        assertTrue(second > first * 0.9, "but only a little for one sale");
    }

    @Test
    void diamondsHaveADailySellCap() throws Exception {
        PlayerMock p = join();
        p.getInventory().addItem(new ItemStack(Material.DIAMOND, 64), new ItemStack(Material.DIAMOND, 64));
        assertEquals(ShopResult.SOLD, plugin.shop().sell(p, item("minerals", "diamond"), 32).result());
        assertEquals(ShopResult.SELL_LIMIT, plugin.shop().sell(p, item("minerals", "diamond"), 1).result());
    }
}
