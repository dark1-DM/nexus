package dev.nexus.core;

import dev.nexus.core.util.InventoryUtil;
import dev.nexus.core.util.ItemSerializer;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class InventoryAndItemTest {

    private ServerMock server;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void countRemoveSpaceAndGive() {
        PlayerMock p = server.addPlayer();
        ItemStack diamond = ItemStack.of(Material.DIAMOND);
        p.getInventory().addItem(ItemStack.of(Material.DIAMOND, 40), ItemStack.of(Material.DIAMOND, 30));
        ItemStack named = ItemStack.of(Material.DIAMOND, 5);
        named.editMeta(m -> m.displayName(Component.text("Gem")));
        p.getInventory().addItem(named);
        assertEquals(70, InventoryUtil.count(p.getInventory(), diamond), "named diamonds don't match");

        assertFalse(InventoryUtil.remove(p.getInventory(), diamond, 71));
        assertEquals(70, InventoryUtil.count(p.getInventory(), diamond), "nothing removed when short");
        assertTrue(InventoryUtil.remove(p.getInventory(), diamond, 65));
        assertEquals(5, InventoryUtil.count(p.getInventory(), diamond));
        assertEquals(5, InventoryUtil.count(p.getInventory(), named));

        // 36 slots: 2 used (5 diamonds + 5 named) -> 34 empty * 64 + 59 on the partial stack.
        assertEquals(34 * 64 + 59, InventoryUtil.space(p.getInventory(), diamond));
        assertEquals(0, InventoryUtil.give(p.getInventory(), diamond, 200));
        assertEquals(205, InventoryUtil.count(p.getInventory(), diamond));

        p.getInventory().clear();
        for (int i = 0; i < 36; i++) {
            p.getInventory().setItem(i, ItemStack.of(Material.STICK, 64));
        }
        assertFalse(InventoryUtil.fits(p.getInventory(), diamond, 1));
        assertEquals(3, InventoryUtil.give(p.getInventory(), diamond, 3), "reports what didn't fit");
    }

    @Test
    void serializesItemsWithMeta() {
        ItemStack sword = ItemStack.of(Material.DIAMOND_SWORD);
        sword.editMeta(m -> m.displayName(Component.text("Blade")));
        ItemStack back = ItemSerializer.fromBase64(ItemSerializer.toBase64(sword));
        assertTrue(sword.isSimilar(back));
        assertNull(ItemSerializer.fromBase64("not base64!"));
        assertNull(ItemSerializer.fromBase64(""));
    }
}
