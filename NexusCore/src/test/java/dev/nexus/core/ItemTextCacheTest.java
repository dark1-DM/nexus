package dev.nexus.core;

import dev.nexus.core.item.ItemBuilder;
import dev.nexus.core.message.Placeholders;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class ItemTextCacheTest {

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static String plain(net.kyori.adventure.text.Component c) {
        return PlainTextComponentSerializer.plainText().serialize(c);
    }

    @Test
    void staticTextIsParsedOnce() {
        assertSame(TextFormatter.parseItemCached("<gray>Click to open"), TextFormatter.parseItemCached("<gray>Click to open"));
    }

    @Test
    void placeholdersStillApplyPerItem() {
        List<String> lore = List.of("<gray>Price: <white><price>", "<gray>Click to buy", "{price} each");
        ItemStack a = ItemBuilder.of(Material.STONE).lore(lore, Placeholders.of("price", "$5")).build();
        ItemStack b = ItemBuilder.of(Material.STONE).lore(lore, Placeholders.of("price", "$9")).build();
        assertEquals("Price: $5", plain(a.getItemMeta().lore().get(0)));
        assertEquals("Price: $9", plain(b.getItemMeta().lore().get(0)));
        assertEquals("Click to buy", plain(b.getItemMeta().lore().get(1)));
        assertEquals("$9 each", plain(b.getItemMeta().lore().get(2)));
        // Player text stays plain text, never formatting.
        ItemStack c = ItemBuilder.of(Material.STONE).name("<white><name>", Placeholders.of("name", "<red>evil")).build();
        assertEquals("<red>evil", plain(c.getItemMeta().displayName()));
    }

    @Test
    void renamedMaterialsFromOlderConfigsStillWork() {
        assertEquals(Material.IRON_CHAIN, dev.nexus.core.item.ItemParser.parseMaterial("CHAIN"));
        assertEquals(Material.IRON_CHAIN, dev.nexus.core.item.ItemParser.parseMaterial("chain"));
        assertEquals(null, dev.nexus.core.item.ItemParser.parseMaterial("NOT_A_THING"));
    }
}
