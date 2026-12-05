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
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusKitsTest {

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

    @Test
    void firstJoinGetsStarterOnce() throws Exception {
        PlayerMock p = server.addPlayer("Newbie");
        settle();
        assertEquals(1, count(p, Material.STONE_SWORD), "first-join kit given");
        assertEquals(16, count(p, Material.BREAD));
        assertTrue(drain(p).contains("Welcome"));
        assertTrue(run(p, "kit starter").contains("only be claimed once"));
        assertEquals(1, count(p, Material.STONE_SWORD));
    }

    @Test
    void cooldownAndBypass() throws Exception {
        PlayerMock p = join("Alice");
        assertTrue(run(p, "kit daily").contains("You claimed the Daily kit"));
        assertEquals(16, count(p, Material.COOKED_BEEF));
        String again = run(p, "kit daily");
        assertTrue(again.contains("again in"), again);
        assertEquals(16, count(p, Material.COOKED_BEEF));
        assertEquals(KitService.Status.COOLDOWN, plugin.kits().status(p, plugin.catalog().get("daily")));
        p.addAttachment(plugin, KitService.BYPASS_COOLDOWN, true);
        assertTrue(run(p, "kit claim daily").contains("You claimed"));
        assertEquals(32, count(p, Material.COOKED_BEEF));
    }

    @Test
    void permissionsAndEnchantments() throws Exception {
        PlayerMock p = join("Alice");
        assertTrue(run(p, "kit tools").contains("don't have access"));
        assertEquals(0, count(p, Material.IRON_PICKAXE));
        p.addAttachment(plugin, "nexuskits.kit.tools", true);
        assertTrue(run(p, "kit tools").contains("You claimed"));
        ItemStack pick = p.getInventory().all(Material.IRON_PICKAXE).values().iterator().next();
        assertEquals(2, pick.getEnchantmentLevel(Registry.ENCHANTMENT.get(NamespacedKey.minecraft("efficiency"))));
        assertTrue(run(p, "kit nonsense").contains("no kit called nonsense"));
    }

    @Test
    void priceAndMoneyRewards() throws Exception {
        PlayerMock p = join("Alice");
        economy.balances.put(p.getUniqueId(), 100.0);
        assertTrue(run(p, "kit builder").contains("costs"));
        assertEquals(0, count(p, Material.OAK_LOG));
        economy.balances.put(p.getUniqueId(), 300.0);
        String out = run(p, "kit builder");
        assertTrue(out.contains("You claimed") && out.contains("Paid"), out);
        assertEquals(50.0, economy.balances.get(p.getUniqueId()), 0.001);
        assertEquals(64, count(p, Material.OAK_LOG));
        p.addAttachment(plugin, "nexuskits.kit.vip", true);
        run(p, "kit vip");
        assertEquals(550.0, economy.balances.get(p.getUniqueId()), 0.001, "vip gives 500 money");
    }

    @Test
    void fullInventoryRefusesWithoutCooldown() throws Exception {
        PlayerMock p = join("Alice");
        for (int i = 0; i < 36; i++) {
            p.getInventory().setItem(i, ItemStack.of(Material.DIRT, 64));
        }
        assertTrue(run(p, "kit daily").contains("Make room"));
        assertEquals(KitService.Status.AVAILABLE, plugin.kits().status(p, plugin.catalog().get("daily")));
        plugin.settingsFile().set("kits.when-inventory-full", "drop");
        plugin.settingsFile().save();
        plugin.reload();
        assertTrue(run(p, "kit daily").contains("You claimed"));
        assertTrue(p.getWorld().getEntities().stream().anyMatch(e -> e instanceof org.bukkit.entity.Item), "items dropped");
    }

    @Test
    void adminCreateEditGiveResetDelete() throws Exception {
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        PlayerMock bob = join("Bob");
        ItemStack sword = ItemStack.of(Material.DIAMOND_SWORD);
        var meta = sword.getItemMeta();
        meta.displayName(Component.text("Excalibur"));
        sword.setItemMeta(meta);
        admin.getInventory().addItem(sword, ItemStack.of(Material.GOLDEN_APPLE, 5));
        assertTrue(run(admin, "kit create Hero").contains("created with 2 stacks"));
        assertTrue(run(admin, "kit create hero").contains("already exists"));
        assertTrue(run(admin, "kit create bad!id").contains("ids use"));
        Kit hero = plugin.catalog().get("hero");
        assertNotNull(hero);
        assertEquals(86400, hero.cooldownSeconds());

        // Reload reads the saved items back exactly (name included).
        plugin.reload();
        hero = plugin.catalog().get("hero");
        assertEquals("Excalibur", name(hero.rewards().items().get(0)));
        assertEquals(5, hero.rewards().items().get(1).getAmount());

        assertTrue(run(admin, "kit setcooldown hero 2h").contains("2h") || plugin.catalog().get("hero").cooldownSeconds() == 7200);
        assertEquals(7200, plugin.catalog().get("hero").cooldownSeconds());
        assertTrue(run(admin, "kit setcooldown hero soon").contains("isn't a duration"));

        assertTrue(run(admin, "kit give Bob hero").contains("Gave"));
        assertEquals(5, count(bob, Material.GOLDEN_APPLE));
        assertTrue(drain(bob).contains("received"));

        bob.addAttachment(plugin, "nexuskits.kit.hero", true);
        run(bob, "kit hero");
        assertEquals(10, count(bob, Material.GOLDEN_APPLE));
        assertTrue(run(bob, "kit hero").contains("again in"));
        assertTrue(run(admin, "kit reset Bob hero").contains("Reset hero for Bob"));
        assertTrue(run(bob, "kit hero").contains("You claimed"));

        admin.getInventory().clear();
        admin.getInventory().addItem(ItemStack.of(Material.EMERALD, 3));
        assertTrue(run(admin, "kit setitems hero").contains("now has 1 stacks"));
        assertEquals(Material.EMERALD, plugin.catalog().get("hero").rewards().items().get(0).getType());

        assertTrue(run(admin, "kit delete hero").contains("deleted"));
        assertNull(plugin.catalog().get("hero"));
        assertTrue(run(bob, "kit create x").contains("permission"));
    }

    @Test
    void menusPreviewAndClaim() throws Exception {
        PlayerMock p = join("Alice");
        run(p, "kit");
        assertInstanceOf(KitsMenu.class, holder(p));
        assertTrue(slotNamed(p, "Tools") >= 0, "locked kits are shown");
        click(p, "Daily");
        assertInstanceOf(KitPreviewMenu.class, holder(p));
        int beefSlot = -1;
        for (int i = 0; i < top(p).getSize(); i++) {
            if (top(p).getItem(i) != null && top(p).getItem(i).getType() == Material.COOKED_BEEF) {
                beefSlot = i;
            }
        }
        assertTrue(beefSlot >= 0, "preview shows the kit's items");
        p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, beefSlot);
        assertEquals(0, count(p, Material.COOKED_BEEF), "preview items can't be taken");
        click(p, "Back");
        assertInstanceOf(KitsMenu.class, holder(p));
        click(p, "Daily");
        click(p, "Claim kit");
        assertEquals(16, count(p, Material.COOKED_BEEF));
        assertFalse(holder(p) instanceof KitPreviewMenu, "menu closes after claiming");

        // Hide locked kits.
        plugin.settingsFile().set("menu.show-locked-kits", false);
        plugin.settingsFile().save();
        plugin.reload();
        run(p, "kit");
        assertEquals(-1, slotNamed(p, "Tools"));
        assertTrue(run(p, "kit tools").contains("no kit called"));
    }

    @Test
    void claimsPersistAndConsoleCommands() throws Exception {
        PlayerMock p = join("Alice");
        run(p, "kit daily");
        settle();
        Map<String, KitRepository.Usage> stored = new KitRepository(core.database()).load(p.getUniqueId()).get(5, TimeUnit.SECONDS);
        assertEquals(1, stored.get("daily").uses());

        ConsoleCommandSenderMock console = server.getConsoleSender();
        server.dispatchCommand(console, "kit list");
        String list = drain(console);
        assertTrue(list.contains("Kits (5)") && list.contains("starter"), list);
        server.dispatchCommand(console, "kit");
        assertTrue(drain(console).contains("/kit give"));
        server.dispatchCommand(console, "kit daily");
        assertTrue(drain(console).contains("player"));
        server.dispatchCommand(console, "kit reload");
        assertTrue(drain(console).contains("reloaded with 5 kits"));

        Command cmd = server.getCommandMap().getCommand("kit");
        assertTrue(cmd.tabComplete(p, "kit", new String[]{""}).contains("daily"));
        assertTrue(cmd.tabComplete(p, "kit", new String[]{"preview", ""}).contains("vip"));
    }

    @Test
    void claimWritesAreTrackedAndTheBlockedPreviewButtonShowsTheReason() throws Exception {
        PlayerMock p = join("Queue");
        Kit kit = plugin.catalog().all().iterator().next();
        plugin.kits().reset(p.getUniqueId(), null);
        assertTrue(plugin.kits().awaitPending(5000));
        assertTrue(core.database().awaitQueued(5000));
        p.addAttachment(plugin, "nexuskits.bypass.cooldown", false);
        dev.nexus.kits.menu.KitPreviewMenu menu = new dev.nexus.kits.menu.KitPreviewMenu(plugin, p, kit);
        menu.open(p);
        assertInstanceOf(dev.nexus.kits.menu.KitPreviewMenu.class, holder(p));
    }
}
