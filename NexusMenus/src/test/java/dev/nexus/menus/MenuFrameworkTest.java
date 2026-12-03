package dev.nexus.menus;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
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
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Menu framework basics: item protection, click cooldown, templates and pagination (moved from NexusCore). */
class MenuFrameworkTest {

    private ServerMock server;
    private NexusMenus plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        MockBukkit.load(NexusCore.class);
        plugin = MockBukkit.load(NexusMenus.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    /** Simple test menu with one clickable and one display item. */
    static final class TestMenu extends Menu {
        final AtomicInteger clicks = new AtomicInteger();

        TestMenu(Plugin owner) {
            super(owner, Component.text("Test"), 3);
        }

        @Override
        protected void render() {
            set(13, new ItemStack(Material.DIAMOND), click -> clicks.incrementAndGet());
            set(0, new ItemStack(Material.STONE));
        }
    }

    @Test
    void menuCancelsAllItemMovementAndRunsActions() {
        PlayerMock p = server.addPlayer();
        p.getInventory().setItem(0, new ItemStack(Material.GOLD_INGOT, 5));
        TestMenu menu = new TestMenu(plugin);
        menu.open(p);
        assertSame(menu, p.getOpenInventory().getTopInventory().getHolder());

        InventoryClickEvent click = p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, 13);
        assertTrue(click.isCancelled());
        assertEquals(1, menu.clicks.get());

        InventoryClickEvent display = p.simulateInventoryClick(p.getOpenInventory(), ClickType.SHIFT_LEFT, 0);
        assertTrue(display.isCancelled());

        // Shift-click from the player's own inventory (raw slot 27 = first storage slot below a 3-row menu).
        InventoryClickEvent fromBottom = p.simulateInventoryClick(p.getOpenInventory(), ClickType.SHIFT_LEFT, 27 + 27);
        assertTrue(fromBottom.isCancelled());
        assertEquals(1, menu.clicks.get());
        assertEquals(Material.DIAMOND, p.getOpenInventory().getTopInventory().getItem(13).getType());
    }

    @Test
    void anotherPluginCannotUncancelMenuClicks() {
        // A badly behaved plugin that un-cancels every click at HIGH priority (after Nexus cancels at LOWEST).
        org.bukkit.plugin.Plugin rogue = MockBukkit.createMockPlugin("RogueSorter");
        server.getPluginManager().registerEvent(InventoryClickEvent.class, new org.bukkit.event.Listener() { },
                org.bukkit.event.EventPriority.HIGH, (listener, event) -> ((InventoryClickEvent) event).setCancelled(false),
                rogue, false);
        PlayerMock p = server.addPlayer();
        TestMenu menu = new TestMenu(plugin);
        menu.open(p);
        InventoryClickEvent take = p.simulateInventoryClick(p.getOpenInventory(), ClickType.SHIFT_LEFT, 0);
        assertTrue(take.isCancelled(), "Nexus cancels again at HIGHEST");
    }

    @Test
    void clickCooldownPreventsSpam() {
        PlayerMock p = server.addPlayer();
        NexusMenus.service().configure(10_000, "");
        TestMenu menu = new TestMenu(plugin);
        menu.open(p);
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, 13);
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, 13);
        assertEquals(1, menu.clicks.get());
    }

    static final class PagedMenu extends PaginatedMenu {
        final MenuTemplate template;
        final List<MenuItem> entries = new ArrayList<>();

        PagedMenu(Plugin owner, MenuTemplate template, int count) {
            super(owner, template.title(null), template.rows());
            this.template = template;
            for (int i = 0; i < count; i++) {
                entries.add(MenuItem.display(new ItemStack(Material.PAPER, 1)));
            }
        }

        @Override
        protected List<Integer> contentSlots() {
            return template.slots('.');
        }

        @Override
        protected List<MenuItem> entries() {
            return entries;
        }

        @Override
        protected void renderFrame() {
            template.apply(this, null, Map.of());
        }
    }

    @Test
    void templateMenusPaginateAndHideUnavailableButtons() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("""
                title: "<gold>Paged"
                layout:
                  - "#.......#"
                  - "<###C###>"
                items:
                  '#': { material: BLACK_STAINED_GLASS_PANE, name: " " }
                  '<': { material: ARROW, name: "Prev", action: previous-page }
                  '>': { material: ARROW, name: "Next", action: next-page }
                  'C': { material: BARRIER, name: "Close", action: close }
                """);
        MenuTemplate template = MenuTemplate.from(yaml);
        assertEquals(2, template.rows());
        assertEquals(List.of(1, 2, 3, 4, 5, 6, 7), template.slots('.'));

        PlayerMock p = server.addPlayer();
        PagedMenu menu = new PagedMenu(plugin, template, 10);
        menu.open(p);
        var top = p.getOpenInventory().getTopInventory();
        assertEquals(2, menu.pageCount());
        assertNull(top.getItem(9), "no previous button on page 1");
        assertEquals(Material.ARROW, top.getItem(17).getType());
        assertEquals(Material.PAPER, top.getItem(7).getType());

        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, 17);
        assertEquals(1, menu.page());
        assertEquals(Material.ARROW, top.getItem(9).getType());
        assertNull(top.getItem(17), "no next button on last page");
        assertEquals(Material.PAPER, top.getItem(3).getType());
        assertNull(top.getItem(4), "only 3 entries on page 2");
        assertEquals(Material.BLACK_STAINED_GLASS_PANE, top.getItem(0).getType());

        String title = TextFormatter.plain(menu.title());
        assertEquals("Paged", title);
    }

}
