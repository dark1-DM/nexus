package dev.nexus.menus;

import dev.nexus.core.NexusCore;

import dev.nexus.core.api.Nexus;
import dev.nexus.core.command.NexusCommand;
import dev.nexus.core.command.SubCommand;
import dev.nexus.core.config.ConfigFile;
import dev.nexus.menus.ConfirmMenu;
import dev.nexus.core.item.ItemParser;
import dev.nexus.menus.Menu;
import dev.nexus.menus.MenuTemplate;
import dev.nexus.menus.panel.AdminMenu;
import dev.nexus.menus.panel.ModulesMenu;
import dev.nexus.core.message.TextFormatter;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;
import org.mockbukkit.mockbukkit.plugin.PluginMock;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Menus, presets, confirm and admin panel together with the command framework (moved from NexusCore). */
class MenusAndCommandTest {

    private ServerMock server;
    private NexusCore core;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(NexusMenus.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static String drain(PlayerMock player) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = player.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    /** The open top inventory; MockBukkit returns null when nothing is open, so use an empty stand-in. */
    private static Inventory top(PlayerMock p) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        return inv != null ? inv : org.bukkit.Bukkit.createInventory(null, 9);
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null
                ? "" : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private static MenuTemplate template(String yaml) throws Exception {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.loadFromString(yaml);
        return MenuTemplate.from(cfg);
    }

    static final class TemplateMenu extends Menu {
        final MenuTemplate template;
        final AtomicInteger custom = new AtomicInteger();

        TemplateMenu(NexusCore core, MenuTemplate template) {
            super(core, template.title(null), template.rows());
            this.template = template;
            template.configure(this);
        }

        @Override
        protected void render() {
            template.apply(this, null, java.util.Map.of("custom", click -> custom.incrementAndGet()));
        }
    }

    @Test
    void presetsNamedSlotsAndBackNavigation() throws Exception {
        MenuTemplate t = template("""
                title: "Child"
                layout:
                  - "#B#C#####"
                items:
                  '#': { preset: filler }
                  'B': { preset: back }
                  'C': { preset: close, name: "<red>Leave" }
                  special:
                    slot: 8
                    material: EMERALD
                    name: "Special"
                    action: custom
                """);
        PlayerMock p = server.addPlayer();
        TemplateMenu parent = new TemplateMenu(core, t);
        TemplateMenu child = new TemplateMenu(core, t);

        child.open(p);
        assertEquals(Material.BLACK_STAINED_GLASS_PANE, top(p).getItem(0).getType());
        assertNull(top(p).getItem(1), "back hidden when there is no parent menu");
        assertEquals("Leave", name(top(p).getItem(3)), "preset key overridden");
        assertEquals(Material.BARRIER, top(p).getItem(3).getType(), "preset material kept");
        assertEquals(Material.EMERALD, top(p).getItem(8).getType());
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, 8);
        assertEquals(1, child.custom.get());

        child.parent(parent);
        NexusMenus.service().configure(0, "");
        child.open(p);
        assertEquals(Material.ARROW, top(p).getItem(1).getType());
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, 1);
        assertSame(parent, top(p).getHolder());
    }

    @Test
    void menuPermissionBlocksUnauthorisedPlayers() throws Exception {
        MenuTemplate t = template("""
                title: "Secret"
                permission: "test.secret"
                rows: 1
                """);
        PlayerMock p = server.addPlayer();
        TemplateMenu menu = new TemplateMenu(core, t);
        assertFalse(menu.open(p));
        assertFalse(top(p).getHolder() instanceof Menu);
        assertTrue(drain(p).contains("You can't open that menu"));
        p.addAttachment(core, "test.secret", true);
        assertTrue(menu.open(p));
        assertSame(menu, top(p).getHolder());
    }

    @Test
    void confirmMenuRunsOnceAndCancelReturnsToParent() throws Exception {
        NexusMenus.service().configure(0, "");
        PlayerMock p = server.addPlayer();
        AtomicInteger confirmed = new AtomicInteger();
        ConfirmMenu menu = ConfirmMenu.builder(core).question("Delete <home>?")
                .placeholders(dev.nexus.core.message.Placeholders.of("home", "base"))
                .onConfirm(pl -> confirmed.incrementAndGet()).open(p);
        assertSame(menu, top(p).getHolder());
        assertEquals("Delete base?", name(top(p).getItem(13)), "info item shows the question");
        assertEquals(Material.LIME_STAINED_GLASS_PANE, top(p).getItem(10).getType());
        var view = p.getOpenInventory();
        p.simulateInventoryClick(view, ClickType.LEFT, 10);
        p.simulateInventoryClick(view, ClickType.LEFT, 11);
        assertEquals(1, confirmed.get(), "confirm can only run once");

        MenuTemplate t = template("title: Parent\nrows: 1\n");
        TemplateMenu parent = new TemplateMenu(core, t);
        AtomicInteger confirmed2 = new AtomicInteger();
        ConfirmMenu.builder(core).onConfirm(pl -> confirmed2.incrementAndGet()).parent(parent).open(p);
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, 16);
        assertEquals(0, confirmed2.get());
        assertSame(parent, top(p).getHolder(), "cancel goes back to the parent menu");
    }

    @Test
    void itemsSupportItemModelsAndCustomModelData() throws Exception {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.loadFromString("""
                material: PAPER
                name: "<#7F5AF0>Ruby"
                item-model: "myserver:ruby"
                custom-model-data: 1001
                glow: true
                lore: ["<gray>Shiny"]
                """);
        ItemStack item = ItemParser.parse(cfg, null);
        assertEquals(NamespacedKey.fromString("myserver:ruby"), item.getItemMeta().getItemModel());
        assertEquals("Ruby", name(item));
        assertEquals(1, item.getItemMeta().lore().size());
    }

    @Test
    void adminPanelNavigationWorksEndToEnd() {
        NexusMenus.service().configure(0, "");
        PlayerMock p = server.addPlayer();
        server.dispatchCommand(p, "nexus");
        assertFalse(top(p).getHolder() instanceof Menu, "non-ops get help instead of the panel");

        p.setOp(true);
        server.dispatchCommand(p, "nexus");
        assertInstanceOf(AdminMenu.class, top(p).getHolder());
        assertEquals(Material.CHEST, top(p).getItem(14).getType());

        // Modules submenu with back button.
        PluginMock other = MockBukkit.createMockPlugin("NexusDemo");
        core.modules().register(other, "demo", () -> { });
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, 14);
        assertInstanceOf(ModulesMenu.class, top(p).getHolder());
        assertEquals(Material.ENCHANTED_BOOK, top(p).getItem(10).getType());
        assertEquals(Material.ARROW, top(p).getItem(39).getType(), "back button present in submenu");
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, 39);
        assertInstanceOf(AdminMenu.class, top(p).getHolder());

        // Reload everything goes through a confirmation menu.
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, 16);
        assertInstanceOf(ConfirmMenu.class, top(p).getHolder());
        drain(p);
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, 10);
        assertTrue(drain(p).contains("Reloaded NexusCore"));
        assertInstanceOf(AdminMenu.class, top(p).getHolder());

        // Debug toggle refreshes the panel in place (reload restored the 150ms anti-spam delay, so reset it).
        NexusMenus.service().configure(0, "");
        boolean before = core.nexusLogger().isDebug();
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, 22);
        assertEquals(!before, core.nexusLogger().isDebug());
    }

    @Test
    void commandFrameworkValidatesAndCompletes() {
        PluginMock other = MockBukkit.createMockPlugin("NexusDemo");
        ConfigFile cfg = core.configs().load(core, "config.yml");
        cfg.set("commands.demo.name", "demo");
        cfg.set("commands.demo.aliases", List.of("dm"));
        NexusCommand cmd = core.commands().create(other, cfg, "demo", "ignored", List.of(), null, core.coreMessages());
        AtomicInteger runs = new AtomicInteger();
        cmd.addSub(SubCommand.of("give").permission("demo.give").minArgs(2).executes(ctx -> {
            if (ctx.onlinePlayerArg(0).isEmpty()) {
                return;
            }
            ctx.intArg(1, 1, 64).ifPresent(n -> runs.addAndGet(n));
        }).completes((s, a) -> a.length == 1 ? List.of("Alice", "Bob") : List.of()));
        cmd.addSub(SubCommand.of("fly").playerOnly().executes(ctx -> runs.incrementAndGet()));
        core.commands().register(cmd);

        PlayerMock p = server.addPlayer("Alice");
        server.dispatchCommand(p, "dm give Alice 5");
        assertTrue(drain(p).contains("permission"));
        p.addAttachment(core, "demo.give", true);
        server.dispatchCommand(p, "dm give Alice");
        assertTrue(drain(p).contains("Usage:"));
        server.dispatchCommand(p, "dm give Alice lots");
        assertTrue(drain(p).contains("lots is not a valid number"));
        server.dispatchCommand(p, "dm give Alice 99");
        assertTrue(drain(p).contains("must be between 1 and 64"));
        server.dispatchCommand(p, "dm give Nobody 5");
        assertTrue(drain(p).contains("Nobody is not online"));
        server.dispatchCommand(p, "demo give Alice 5");
        assertEquals(5, runs.get());
        server.dispatchCommand(p, "demo nope");
        assertTrue(drain(p).contains("Unknown subcommand"));

        server.dispatchCommand(server.getConsoleSender(), "demo fly");
        assertEquals(5, runs.get(), "player-only command refused for console");
        server.dispatchCommand(p, "demo fly");
        assertEquals(6, runs.get());

        assertEquals(List.of("give"), cmd.tabComplete(p, "demo", new String[]{"g"}));
        assertEquals(List.of("Bob"), cmd.tabComplete(p, "demo", new String[]{"give", "B"}));

        cfg.set("commands.off.enabled", false);
        assertNull(core.commands().create(other, cfg, "off", "off", List.of(), null, core.coreMessages()));

        server.getPluginManager().disablePlugin(other);
        assertNull(server.getCommandMap().getCommand("demo"), "commands removed when their plugin disables");
    }

    @Test
    void coreCommandAliasesComeFromConfig() {
        assertNotNull(server.getCommandMap().getCommand("ncore"));
        assertNotNull(server.getCommandMap().getCommand("nexuscore"));
        assertTrue(Nexus.isAvailable());
    }
}
