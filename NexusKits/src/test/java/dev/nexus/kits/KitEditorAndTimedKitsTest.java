package dev.nexus.kits;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.util.InventoryUtil;
import dev.nexus.kits.menu.KitPreviewMenu;
import dev.nexus.kits.menu.KitsMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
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

import java.util.Map;
import java.time.LocalDate;
import dev.nexus.kits.editor.KitEditMenu;
import dev.nexus.kits.editor.KitEditorMenu;
import dev.nexus.kits.editor.KitItemsEditor;
import dev.nexus.menus.ConfirmMenu;
import org.bukkit.event.inventory.InventoryCloseEvent;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KitEditorAndTimedKitsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusKits plugin;
    private TestEconomy economy;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusKits.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
        org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        settle();
        p.getInventory().clear();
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

    private String run(PlayerMock p, String command) throws Exception {
        p.performCommand(command);
        settle();
        return drain(p);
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

    private void click(PlayerMock p, String itemName) {
        int slot = slotNamed(p, itemName);
        assertTrue(slot >= 0, "slot named " + itemName);
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, slot);
        server.getScheduler().performTicks(1);
    }

    private static int count(PlayerMock p, Material m) {
        return InventoryUtil.count(p.getInventory(), ItemStack.of(m));
    }


    private KitResult claim(PlayerMock p, String kit) {
        return plugin.kits().claim(p, plugin.catalog().get(kit));
    }

    @Test
    void timedKitsOnlyWithinTheirWindow() throws Exception {
        PlayerMock p = join("Timed");
        LocalDate today = LocalDate.now(plugin.catalog().zone());
        plugin.catalog().set("daily", "available-from", today.plusDays(2).toString());
        Kit kit = plugin.catalog().get("daily");
        assertTrue(kit.isTimed());
        assertEquals(KitService.Status.NOT_STARTED, plugin.kits().status(p, kit));
        String msg = run(p, "kit daily");
        assertTrue(msg.contains("can be claimed from " + today.plusDays(2) + " 00:00"), msg);
        assertEquals(0, count(p, Material.COOKED_BEEF));

        // A window that ended yesterday.
        plugin.catalog().set("daily", "available-from", null);
        plugin.catalog().set("daily", "available-until", today.minusDays(1).toString());
        assertEquals(KitResult.ENDED, claim(p, "daily"));
        // A plain end date includes that whole day, so "until today" is still open.
        plugin.catalog().set("daily", "available-until", today.toString());
        plugin.catalog().set("daily", "available-from", today.minusDays(1) + " 00:00");
        assertEquals(KitResult.CLAIMED, claim(p, "daily"));
        assertEquals(16, count(p, Material.COOKED_BEEF));

        // nexuskits.bypass.schedule ignores the window; bad dates are ignored with a warning.
        plugin.catalog().set("tools", "permission", "");
        plugin.catalog().set("tools", "available-from", "2999-01-01 10:00");
        assertEquals(KitResult.NOT_STARTED, claim(p, "tools"));
        p.addAttachment(plugin, KitService.BYPASS_SCHEDULE, true);
        assertEquals(KitResult.CLAIMED, claim(p, "tools"));
        plugin.catalog().set("builder", "available-from", "next tuesday");
        assertFalse(plugin.catalog().get("builder").isTimed());
        // The menu shows the status line.
        PlayerMock q = join("Viewer");
        plugin.catalog().set("vip", "permission", "");
        plugin.catalog().set("vip", "available-from", "2999-01-01");
        new KitsMenu(plugin, q).open(q);
        server.getScheduler().performTicks(1);
        ItemStack vip = top(q).getItem(slotNamed(q, "VIP"));
        String lore = String.join("\n", vip.getItemMeta().lore().stream().map(TextFormatter::plain).toList());
        assertTrue(lore.contains("Available from 2999-01-01 00:00"), lore);
    }

    @Test
    void timedFirstJoinKitIsSkippedOutsideWindow() throws Exception {
        plugin.catalog().set("starter", "available-until", "2000-01-01");
        PlayerMock p = join("Late");
        settle();
        assertEquals(0, count(p, Material.STONE_SWORD));
    }

    @Test
    void editorCreatesAndEditsAKitInGame() throws Exception {
        PlayerMock normal = join("Normal");
        normal.performCommand("kit editor");
        assertFalse(holder(normal) instanceof KitEditorMenu);

        PlayerMock admin = join("Admin");
        admin.setOp(true);
        admin.getInventory().setItemInMainHand(ItemStack.of(Material.GOLDEN_APPLE));
        admin.performCommand("kit editor");
        server.getScheduler().performTicks(1);
        assertInstanceOf(KitEditorMenu.class, holder(admin));
        click(admin, "New kit");
        assertTrue(core.chatInput().submit(admin, "Bad Id!"));
        server.getScheduler().performTicks(2);
        assertTrue(drain(admin).contains("ids use a-z"));
        assertInstanceOf(KitEditorMenu.class, holder(admin));
        click(admin, "New kit");
        assertTrue(core.chatInput().submit(admin, "event"));
        server.getScheduler().performTicks(2);
        assertInstanceOf(KitEditMenu.class, holder(admin));
        Kit kit = plugin.catalog().get("event");
        assertNotNull(kit);
        assertEquals(Material.GOLDEN_APPLE, kit.icon());

        // Items: a free chest; closing saves it and goes back to the editor.
        click(admin, "Edit items");
        assertInstanceOf(KitItemsEditor.class, holder(admin));
        top(admin).setItem(0, ItemStack.of(Material.DIAMOND, 5));
        top(admin).setItem(10, ItemStack.of(Material.ELYTRA));
        admin.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        server.getScheduler().performTicks(2);
        assertEquals(2, plugin.catalog().get("event").rewards().items().size());
        assertInstanceOf(KitEditMenu.class, holder(admin));
        assertEquals(0, count(admin, Material.DIAMOND), "the editor chest doesn't hand items out");

        prompt(admin, "Price", "250");
        assertEquals(250, plugin.catalog().get("event").cost());
        prompt(admin, "Price", "-3");
        assertEquals(250, plugin.catalog().get("event").cost());
        prompt(admin, "Cooldown", "2h");
        assertEquals(7200, plugin.catalog().get("event").cooldownSeconds());
        prompt(admin, "Permission", "none");
        assertEquals("", plugin.catalog().get("event").permission());
        prompt(admin, "Display name", "<gold>Event");
        assertEquals("<gold>Event", plugin.catalog().get("event").displayName());
        prompt(admin, "Description", "Line one | Line two");
        assertEquals(2, plugin.catalog().get("event").description().size());
        click(admin, "One time");
        assertTrue(plugin.catalog().get("event").oneTime());
        click(admin, "First-join kit");
        assertTrue(plugin.catalog().get("event").firstJoin());
        click(admin, "First-join kit");
        prompt(admin, "Available from", "2030-02-30");
        assertEquals(0, plugin.catalog().get("event").availableFrom(), "invalid date refused");
        prompt(admin, "Available until", "2999-12-31 23:00");
        assertTrue(plugin.catalog().get("event").availableUntil() > 0);
        click(admin, "Icon");
        click(admin, "Iron Sword");
        assertEquals(Material.IRON_SWORD, plugin.catalog().get("event").icon());

        // Survives a reload (written to kits.yml) and works for players.
        plugin.reload();
        Kit saved = plugin.catalog().get("event");
        assertEquals(250, saved.cost());
        assertTrue(saved.oneTime());
        economy.balances.put(normal.getUniqueId(), 300.0);
        assertEquals(KitResult.CLAIMED, plugin.kits().claim(normal, saved));
        assertEquals(50.0, economy.balances.get(normal.getUniqueId()), 0.001);
        assertEquals(5, count(normal, Material.DIAMOND));
        assertEquals(KitResult.ALREADY_CLAIMED, plugin.kits().claim(normal, saved));

        // Delete with confirmation.
        admin.performCommand("kit edit event");
        server.getScheduler().performTicks(1);
        assertInstanceOf(KitEditMenu.class, holder(admin));
        click(admin, "Delete kit");
        assertInstanceOf(ConfirmMenu.class, holder(admin));
        click(admin, "Confirm");
        assertNull(plugin.catalog().get("event"));
        assertInstanceOf(KitEditorMenu.class, holder(admin));
    }

    @Test
    void itemsChestOfADeletedKitGoesBackToThePlayer() throws Exception {
        PlayerMock admin = join("Admin2");
        admin.setOp(true);
        admin.performCommand("kit edit daily");
        server.getScheduler().performTicks(1);
        click(admin, "Edit items");
        assertInstanceOf(KitItemsEditor.class, holder(admin));
        plugin.catalog().delete("daily");
        admin.closeInventory(InventoryCloseEvent.Reason.PLAYER);
        server.getScheduler().performTicks(2);
        assertEquals(16, count(admin, Material.COOKED_BEEF));
        assertNull(plugin.catalog().get("daily"));
    }

    private void prompt(PlayerMock p, String button, String answer) throws Exception {
        assertInstanceOf(KitEditMenu.class, holder(p));
        click(p, button);
        assertTrue(core.chatInput().submit(p, answer), "prompt open for " + button);
        server.getScheduler().performTicks(2);
        drain(p);
    }

    @Test
    void importsEssentialsKits() throws Exception {
        java.io.File ess = new java.io.File(plugin.getDataFolder().getParentFile(), "Essentials");
        ess.mkdirs();
        java.nio.file.Files.writeString(new java.io.File(ess, "kits.yml").toPath(), """
                kits:
                  pvp:
                    delay: 3600
                    items:
                      - diamond_sword 1 sharp:5 unbreaking:3 name:&cBlade lore:First|Second
                      - golden_apple 3
                      - 272 1
                      - steak 16
                      - /broadcast {player} took the pvp kit
                      - $250
                  once:
                    delay: -1
                    items:
                      - minecraft:torch 64
                      - slot:3 iron_sword 1 sharpness:2 player:Notch
                  daily:
                    delay: 60
                    items:
                      - dirt 1
                  "Bad Name":
                    items:
                      - dirt 1
                """);
        java.nio.file.Files.writeString(new java.io.File(ess, "items.json").toPath(), """
                #version: 2.22.0
                {
                  "cooked_beef": { "material": "COOKED_BEEF" },
                  "steak": "cooked_beef"
                }
                """);
        PlayerMock op = join("Op");
        op.setOp(true);
        op.performCommand("kit import essentials");
        String out = "";
        for (int i = 0; i < 50 && !out.contains("Imported"); i++) {
            Thread.sleep(20);
            server.getScheduler().performTicks(1);
            out += drain(op);
        }
        assertTrue(out.contains("Imported 2 kits with 5 items"), out);
        assertTrue(out.contains("Skipped 1 that already exist. Unreadable lines: 2"), out);
        assertTrue(out.contains("pvp: 272 1") && !out.contains("steak"), "Essentials aliases are read from items.json: " + out);
        assertTrue(out.contains("Bad Name: kit id"), out);

        Kit pvp = plugin.catalog().get("pvp");
        assertEquals(3600, pvp.cooldownSeconds());
        assertEquals("essentials.kits.pvp", pvp.permission());
        assertEquals(250, pvp.rewards().money(), 0.001);
        assertEquals(java.util.List.of("broadcast {player} took the pvp kit"), pvp.rewards().commands());
        ItemStack sword = pvp.rewards().items().getFirst();
        assertEquals(Material.DIAMOND_SWORD, sword.getType());
        assertEquals("Blade", TextFormatter.plain(sword.getItemMeta().displayName()));
        assertEquals(2, sword.getItemMeta().lore().size());
        assertEquals(5, sword.getEnchantmentLevel(Registry.ENCHANTMENT.get(NamespacedKey.minecraft("sharpness"))));
        assertEquals(3, sword.getEnchantmentLevel(Registry.ENCHANTMENT.get(NamespacedKey.minecraft("unbreaking"))));
        Kit once = plugin.catalog().get("once");
        assertTrue(once.oneTime());
        assertEquals(64, once.rewards().items().getFirst().getAmount());
        assertEquals(Material.IRON_SWORD, once.rewards().items().get(1).getType(), "slot: prefix of /createkit");
        assertTrue(out.contains("without these item details") && out.contains("once: player"), out);
        assertEquals(Material.COOKED_BEEF, pvp.rewards().items().get(2).getType());
        // The existing NexusKits "daily" kit was kept.
        assertEquals(86400, plugin.catalog().get("daily").cooldownSeconds());

        // Imported kits work and keep the Essentials permission; they survive a reload.
        plugin.reload();
        PlayerMock p = join("Fighter");
        economy.balances.put(p.getUniqueId(), 0.0);
        assertEquals(KitResult.NO_PERMISSION, plugin.kits().claim(p, plugin.catalog().get("pvp")));
        p.addAttachment(plugin, "essentials.kits.pvp", true);
        assertEquals(KitResult.CLAIMED, plugin.kits().claim(p, plugin.catalog().get("pvp")));
        assertTrue(java.util.Arrays.stream(p.getInventory().getContents())
                .anyMatch(i -> i != null && i.getType() == Material.DIAMOND_SWORD && i.getItemMeta().hasEnchants()));
        assertEquals(250.0, economy.balances.get(p.getUniqueId()), 0.001);
    }
}
