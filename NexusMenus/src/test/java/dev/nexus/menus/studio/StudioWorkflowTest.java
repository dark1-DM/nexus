package dev.nexus.menus.studio;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.menus.Menu;
import dev.nexus.menus.NexusMenus;
import dev.nexus.menus.panel.AdminMenu;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** GUI Studio against the real NexusMenus plugin: discovery, the editor flow, saving and reloading a menu. */
class StudioWorkflowTest {

    private ServerMock server;
    private NexusMenus plugin;
    private PlayerMock admin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        MockBukkit.load(NexusCore.class);
        plugin = MockBukkit.load(NexusMenus.class);
        plugin.menusConfig().raw().set("menus.admin.permission", "");
        plugin.service().configure(0, null);
        admin = server.addPlayer();
        admin.addAttachment(plugin, "nexus.menus.studio", true);
        admin.addAttachment(plugin, "nexus.command.menu", true);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static String plain(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null
                ? "" : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private void click(int slot) {
        admin.simulateInventoryClick(admin.getOpenInventory(), ClickType.LEFT, slot);
    }

    @Test
    void registryListsTheMenusOfNexusMenusAndSkipsSharedParts() {
        Optional<MenuRegistry.Entry> admin = plugin.studioRegistry().find("NexusMenus", "menus.admin");
        assertTrue(admin.isPresent());
        assertTrue(plugin.studioRegistry().plugins().contains("NexusMenus"));
        assertTrue(plugin.studioRegistry().entries().stream().noneMatch(e -> e.path().startsWith("presets")
                || e.path().startsWith("layout-presets")), "presets are not menus");
        assertTrue(plugin.studioRegistry().findLoose("NexusMenus", "admin").isPresent(), "short names resolve");
    }

    @Test
    void customizationChangesTheTitleLayoutAndButtonsOfARealMenu() throws Exception {
        MenuRegistry.Entry entry = plugin.studioRegistry().find("NexusMenus", "menus.admin").orElseThrow();
        int originalRows = MenuCompare.rows(entry);
        Menu before = new AdminMenu(plugin);
        before.open(admin);
        String originalTitle = TextFormatter.plain(before.title());

        MenuCustomization custom = MenuCustomization.EMPTY.withTitle("<gold>My hub")
                .withSlot(10, MenuCustomization.SlotEdit.button(java.util.Map.of("material", "EMERALD", "name", "<green>Custom", "action", "close")));
        plugin.studioStore().save("NexusMenus", "menus.admin", custom);

        Menu after = new AdminMenu(plugin);
        after.open(admin);
        assertEquals("My hub", TextFormatter.plain(after.title()));
        assertFalse(originalTitle.equals("My hub"));
        assertEquals(originalRows, after.rows());
        assertEquals(Material.EMERALD, after.getInventory().getItem(10).getType());
        assertEquals("Custom", plain(after.getInventory().getItem(10)));

        // The plugin's own definition was not touched.
        assertEquals(originalTitle, TextFormatter.plain(
                dev.nexus.menus.MenuTemplate.preview(entry.section(), MenuCustomization.EMPTY).title(null)));

        // Reset puts everything back.
        plugin.studioStore().reset("NexusMenus", "menus.admin");
        Menu reset = new AdminMenu(plugin);
        reset.open(admin);
        assertEquals(originalTitle, TextFormatter.plain(reset.title()));
        assertFalse(reset.getInventory().getItem(10) != null && reset.getInventory().getItem(10).getType() == Material.EMERALD
                && "Custom".equals(plain(reset.getInventory().getItem(10))));
    }

    @Test
    void invalidFileFallsBackToThePluginsOwnMenu() throws Exception {
        Path file = plugin.getDataFolder().toPath().resolve("customizations/NexusMenus/menus.admin.yml");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "schema: 1\nrows: 12\n");
        plugin.studioStore().load();
        assertTrue(plugin.studioStore().errors().containsKey("NexusMenus:menus.admin"));
        Menu menu = new AdminMenu(plugin);
        assertTrue(menu.open(admin));
        assertNotNull(menu.getInventory());
    }

    @Test
    void editorFlowChangesAButtonAndSaves() throws Exception {
        new StudioPluginsMenu(plugin).open(admin);
        assertInstanceOf(StudioPluginsMenu.class, admin.getOpenInventory().getTopInventory().getHolder());
        MenuRegistry.Entry entry = plugin.studioRegistry().find("NexusMenus", "menus.admin").orElseThrow();
        StudioEditorMenu.open(plugin, admin, entry, null);
        assertInstanceOf(StudioEditorMenu.class, admin.getOpenInventory().getTopInventory().getHolder());

        // Slot 10 holds the NexusCore info button in the admin panel; open its editor.
        click(10);
        assertInstanceOf(StudioSlotMenu.class, admin.getOpenInventory().getTopInventory().getHolder());
        // Toggle glow (template char 'G' at row 1, column 7 => slot 16), then go back to the editor (B at slot 36).
        click(16);
        StudioSession session = plugin.studioSession(admin, entry);
        assertTrue(session.draft().slot(10) != null && !session.draft().slot(10).removed());
        assertEquals(Boolean.TRUE, session.draft().slot(10).item().get("glow"));
        assertTrue(session.dirty());
        click(36);
        assertInstanceOf(StudioEditorMenu.class, admin.getOpenInventory().getTopInventory().getHolder());

        // Undo (toolbar slot 46) removes the change again.
        click(46);
        assertTrue(session.draft().isEmpty());
        // Redo (47), then save (52).
        click(47);
        assertFalse(session.draft().isEmpty());
        click(52);
        server.getScheduler().performTicks(5);
        Thread.sleep(300);
        server.getScheduler().performTicks(5);
        assertTrue(plugin.studioStore().isCustomized("NexusMenus", "menus.admin"));
        assertFalse(session.dirty());
        assertEquals(Boolean.TRUE, plugin.studioStore().find("NexusMenus", "menus.admin").orElseThrow().slot(10).item().get("glow"));
    }

    @Test
    void visibleIfHidesAButtonFromViewersWhoFailTheRule() throws Exception {
        java.util.Map<String, Object> item = new java.util.LinkedHashMap<>();
        item.put("material", "EMERALD");
        item.put("name", "Vip only");
        item.put("visible-if", java.util.List.of("permission:test.vip"));
        item.put("sound", "success");
        plugin.studioStore().save("NexusMenus", "menus.admin", MenuCustomization.EMPTY
                .withSlot(10, MenuCustomization.SlotEdit.button(item)));
        Menu without = new AdminMenu(plugin);
        without.open(admin);
        assertFalse(without.getInventory().getItem(10) != null && without.getInventory().getItem(10).getType() == Material.EMERALD);
        admin.addAttachment(plugin, "test.vip", true);
        Menu with = new AdminMenu(plugin);
        with.open(admin);
        assertEquals(Material.EMERALD, with.getInventory().getItem(10).getType());
    }

    @Test
    void backupsMenuLoadsAnEarlierVersionIntoTheDraft() throws Exception {
        MenuRegistry.Entry entry = plugin.studioRegistry().find("NexusMenus", "menus.admin").orElseThrow();
        plugin.studioStore().save("NexusMenus", "menus.admin", MenuCustomization.EMPTY.withTitle("first"));
        plugin.studioStore().save("NexusMenus", "menus.admin", MenuCustomization.EMPTY.withTitle("second"));
        StudioEditorMenu.open(plugin, admin, entry, null);
        StudioSession session = plugin.studioSession(admin, entry);
        assertEquals("second", session.draft().title());
        click(50);
        server.getScheduler().performTicks(2);
        Thread.sleep(300);
        server.getScheduler().performTicks(2);
        assertInstanceOf(StudioBackupsMenu.class, admin.getOpenInventory().getTopInventory().getHolder());
        click(10);
        assertEquals("first", session.draft().title());
        assertTrue(session.dirty());
        assertInstanceOf(StudioEditorMenu.class, admin.getOpenInventory().getTopInventory().getHolder());
    }

    @Test
    void contentSlotsOfPaginatedMenusCannotBeEdited() {
        MenuRegistry.Entry modules = plugin.studioRegistry().find("NexusMenus", "menus.modules").orElseThrow();
        StudioEditorMenu.open(plugin, admin, modules, null);
        // Slot 10 is inside the module list ('.' area): clicking it must not open the slot editor.
        click(10);
        assertInstanceOf(StudioEditorMenu.class, admin.getOpenInventory().getTopInventory().getHolder());
    }

    /** Row count of a menu as the plugin defines it. */
    private static final class MenuCompare {
        static int rows(MenuRegistry.Entry entry) {
            return dev.nexus.menus.MenuTemplate.preview(entry.section(), MenuCustomization.EMPTY).rows();
        }
    }
}
