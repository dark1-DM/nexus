package dev.nexus.menus.studio;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MenuCustomizationTest {

    /** Material lookups need a server for the registries; without one the first use poisons the whole test JVM. */
    @BeforeEach
    void startServer() {
        MockBukkit.mock();
    }

    @AfterEach
    void stopServer() {
        MockBukkit.unmock();
    }

    private static final List<String> LAYOUT = List.of("#########", "#.......#", "B###X###C");

    private static ConfigurationSection items() {
        MemoryConfiguration items = new MemoryConfiguration();
        items.set("#.material", "GRAY_STAINED_GLASS_PANE");
        items.set("B.material", "ARROW");
        items.set("B.action", "back");
        items.set("X.material", "NETHER_STAR");
        items.set("C.material", "BARRIER");
        items.set("help.material", "BOOK");
        items.set("help.slot", 22);
        return items;
    }

    private static Map<String, Object> button(String material, String name) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("material", material);
        m.put("name", name);
        return m;
    }

    @Test
    void replacesLayoutCharacterSlotWithTheCustomButton() {
        MenuCustomization c = MenuCustomization.EMPTY.withSlot(0, MenuCustomization.SlotEdit.button(button("DIAMOND", "<aqua>Hi")));
        MenuCustomization.Applied applied = c.apply(LAYOUT, items());
        assertEquals(' ', applied.layout().get(0).charAt(0));
        assertEquals('#', applied.layout().get(0).charAt(1), "neighbours keep their character");
        ConfigurationSection added = applied.items().getConfigurationSection("studio-0");
        assertNotNull(added);
        assertEquals("DIAMOND", added.getString("material"));
        assertEquals(0, added.getInt("slot"));
        assertTrue(applied.skipped().isEmpty());
    }

    @Test
    void removingASlotDropsItsLayoutCharacterAndExplicitSlotItems() {
        MenuCustomization c = MenuCustomization.EMPTY
                .withSlot(18, MenuCustomization.SlotEdit.remove())
                .withSlot(22, MenuCustomization.SlotEdit.remove());
        MenuCustomization.Applied applied = c.apply(LAYOUT, items());
        assertEquals(' ', applied.layout().get(2).charAt(0));
        assertFalse(applied.items().contains("help"), "the item that named slot 22 is gone");
        assertTrue(applied.items().contains("B"), "the shared definition stays for other slots");
        assertNull(applied.items().getConfigurationSection("studio-18"));
    }

    @Test
    void itemListedForSeveralSlotsKeepsTheOthers() {
        MemoryConfiguration items = new MemoryConfiguration();
        items.set("pane.material", "GLASS_PANE");
        items.set("pane.slots", List.of(1, 2, 3));
        MenuCustomization.Applied applied = MenuCustomization.EMPTY.withSlot(2, MenuCustomization.SlotEdit.remove())
                .apply(List.of("         "), items);
        assertEquals(List.of(1, 3), applied.items().getConfigurationSection("pane").getList("slots"));
    }

    @Test
    void slotsThePluginFillsItselfAreSkippedNotOverwritten() {
        MenuCustomization c = MenuCustomization.EMPTY.withSlot(10, MenuCustomization.SlotEdit.button(button("DIAMOND", "x")));
        MenuCustomization.Applied applied = c.apply(LAYOUT, items());
        assertEquals('.', applied.layout().get(1).charAt(1));
        assertEquals(1, applied.skipped().size());
        assertTrue(applied.skipped().get(0).contains("slot 10"));
    }

    @Test
    void shrinkingIsRefusedWhenItWouldCutPluginContent() {
        MenuCustomization.Applied cut = MenuCustomization.EMPTY.withRows(1).apply(LAYOUT, items());
        assertEquals(3, cut.layout().size());
        assertEquals(1, cut.skipped().size());
        // Rows with only plugin-defined buttons can go.
        MenuCustomization.Applied ok = MenuCustomization.EMPTY.withRows(2).apply(LAYOUT, items());
        assertEquals(2, ok.layout().size());
        MenuCustomization.Applied grown = MenuCustomization.EMPTY.withRows(5).apply(LAYOUT, items());
        assertEquals(5, grown.layout().size());
        assertEquals(" ".repeat(9), grown.layout().get(4));
    }

    @Test
    void validationNamesTheBadField() {
        MenuCustomization.Invalid e = assertThrows(MenuCustomization.Invalid.class, () -> MenuCustomization.EMPTY
                .withSlot(3, MenuCustomization.SlotEdit.button(button("NOT_AN_ITEM", "x"))));
        assertTrue(e.getMessage().contains("slots.3.material"), e.getMessage());
        assertThrows(MenuCustomization.Invalid.class, () -> MenuCustomization.EMPTY.withSlot(54, MenuCustomization.SlotEdit.remove()));
        assertThrows(MenuCustomization.Invalid.class, () -> MenuCustomization.EMPTY.withRows(7));
        assertThrows(MenuCustomization.Invalid.class, () -> MenuCustomization.EMPTY.withTitle("a\nb"));
        assertThrows(MenuCustomization.Invalid.class, () -> MenuCustomization.EMPTY.withTitle("x".repeat(300)));
        Map<String, Object> unknown = button("STONE", "x");
        unknown.put("materail", "typo");
        assertThrows(MenuCustomization.Invalid.class, () -> MenuCustomization.EMPTY.withSlot(1, MenuCustomization.SlotEdit.button(unknown)));
        Map<String, Object> badAction = button("STONE", "x");
        badAction.put("action", "do something odd!");
        assertThrows(MenuCustomization.Invalid.class, () -> MenuCustomization.EMPTY.withSlot(1, MenuCustomization.SlotEdit.button(badAction)));
        Map<String, Object> good = button("STONE", "x");
        good.put("action", "command:spawn");
        good.put("permission", "nexus.warps.use");
        good.put("custom-model-data", 12);
        good.put("lore", List.of("a", "b"));
        good.put("sound", "entity.player.levelup");
        good.put("visible-if", List.of("permission:x.y", "placeholder:%nexus_balance% >= 100"));
        MenuCustomization.EMPTY.withSlot(1, MenuCustomization.SlotEdit.button(good));
        Map<String, Object> badRule = button("STONE", "x");
        badRule.put("visible-if", List.of("whenever"));
        assertThrows(MenuCustomization.Invalid.class, () -> MenuCustomization.EMPTY.withSlot(1, MenuCustomization.SlotEdit.button(badRule)));
        Map<String, Object> tooMany = button("STONE", "x");
        tooMany.put("visible-if", List.of("permission:a", "permission:b", "permission:c", "permission:d", "permission:e", "permission:f"));
        assertThrows(MenuCustomization.Invalid.class, () -> MenuCustomization.EMPTY.withSlot(1, MenuCustomization.SlotEdit.button(tooMany)));
        Map<String, Object> badSound = button("STONE", "x");
        badSound.put("sound", "no spaces allowed");
        assertThrows(MenuCustomization.Invalid.class, () -> MenuCustomization.EMPTY.withSlot(1, MenuCustomization.SlotEdit.button(badSound)));
    }

    @Test
    void fileRoundTripKeepsEverything() {
        Map<String, Object> b = button("EMERALD", "<green>Shop");
        b.put("lore", List.of("one", "two"));
        b.put("glow", true);
        b.put("action", "command:shop");
        MenuCustomization c = MenuCustomization.EMPTY.withTitle("<gold>Hub").withRows(4)
                .withSlot(13, MenuCustomization.SlotEdit.button(b)).withSlot(20, MenuCustomization.SlotEdit.remove());
        YamlConfiguration yaml = c.toYaml("menus.hub");
        YamlConfiguration reread = new YamlConfiguration();
        try {
            reread.loadFromString(yaml.saveToString());
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        assertEquals(c, MenuCustomization.parse(reread));
        assertEquals(MenuCustomization.SCHEMA, reread.getInt("schema"));
    }

    @Test
    void parseRejectsNewerSchemaUnknownKeysAndBadSlots() throws Exception {
        YamlConfiguration newer = new YamlConfiguration();
        newer.loadFromString("schema: 99\ntitle: x\n");
        assertTrue(assertThrows(MenuCustomization.Invalid.class, () -> MenuCustomization.parse(newer)).getMessage().contains("newer"));
        YamlConfiguration unknown = new YamlConfiguration();
        unknown.loadFromString("schema: 1\ntilte: x\n");
        assertThrows(MenuCustomization.Invalid.class, () -> MenuCustomization.parse(unknown));
        YamlConfiguration badSlot = new YamlConfiguration();
        badSlot.loadFromString("schema: 1\nslots:\n  abc: { remove: true }\n");
        assertThrows(MenuCustomization.Invalid.class, () -> MenuCustomization.parse(badSlot));
        YamlConfiguration missingMaterial = new YamlConfiguration();
        missingMaterial.loadFromString("schema: 1\nslots:\n  4: { name: x }\n");
        assertThrows(MenuCustomization.Invalid.class, () -> MenuCustomization.parse(missingMaterial));
        YamlConfiguration empty = new YamlConfiguration();
        assertTrue(MenuCustomization.parse(empty).isEmpty());
    }

    @Test
    void sessionUndoRedoAndDirtyTracking() {
        StudioSession session = new StudioSession(new MenuRegistry.Entry("P", "menus.x", new MemoryConfiguration()), null);
        assertFalse(session.dirty());
        session.change(session.draft().withTitle("A"));
        session.change(session.draft().withTitle("B"));
        session.change(session.draft().withTitle("B")); // same value: not a step
        assertEquals(2, session.undoSteps());
        assertTrue(session.dirty());
        assertTrue(session.undo());
        assertEquals("A", session.draft().title());
        assertTrue(session.redo());
        assertEquals("B", session.draft().title());
        session.markSaved();
        assertFalse(session.dirty());
        session.undo();
        session.undo();
        assertFalse(session.undo());
        assertNull(session.draft().title());
        assertTrue(session.draft().isEmpty());
        for (int i = 0; i < StudioSession.HISTORY + 20; i++) {
            session.change(session.draft().withTitle("t" + i));
        }
        assertEquals(StudioSession.HISTORY, session.undoSteps());
    }
}
