package dev.nexus.crates;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.util.InventoryUtil;
import dev.nexus.crates.menu.OpeningMenu;
import dev.nexus.crates.menu.PreviewMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.concurrent.TimeUnit;
import java.util.random.RandomGenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusCratesTest {

    private ServerMock server;
    private NexusCore core;
    private NexusCrates plugin;
    private TestEconomy economy;
    private World world;
    private double roll;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusCrates.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        plugin.crates().setRandom(new RandomGenerator() {
            @Override
            public long nextLong() {
                return 0;
            }

            @Override
            public double nextDouble() {
                return roll;
            }
        });
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        for (int i = 0; i < 3; i++) {
            org.junit.jupiter.api.Assertions.assertTrue(core.database().awaitQueued(5000), "database work did not finish");
            server.getScheduler().performTicks(2);
        }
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

    private Block crateBlock(String crate, int x) {
        Block b = world.getBlockAt(x, 64, 0);
        b.setType(Material.CHEST);
        assertTrue(plugin.catalog().addBlock(crate, b.getLocation()));
        return b;
    }

    private PlayerInteractEvent click(PlayerMock p, Block b, Action action) {
        PlayerInteractEvent e = new PlayerInteractEvent(p, action, p.getInventory().getItemInMainHand(), b, BlockFace.UP, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(e);
        return e;
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null
                ? "" : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private void clickItem(PlayerMock p, String text) {
        var inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                p.simulateInventoryClick(p.getOpenInventory(), org.bukkit.event.inventory.ClickType.LEFT, i);
                server.getScheduler().performTicks(1);
                return;
            }
        }
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < inv.getSize(); i++) {
            names.append(name(inv.getItem(i))).append(" | ");
        }
        throw new AssertionError("no item named " + text + " in " + names);
    }

    private Object holder(PlayerMock p) {
        var top = p.getOpenInventory().getTopInventory();
        return top == null ? null : top.getHolder();
    }

    private java.util.List<OpeningLog.Entry> rows(String sqlWhere) throws Exception {
        java.util.List<OpeningLog.Entry> out = new java.util.ArrayList<>();
        try (var c = core.database().getConnection(); var st = c.createStatement();
             var rs = st.executeQuery("SELECT * FROM " + core.database().table("crate_openings") + " WHERE " + sqlWhere)) {
            while (rs.next()) {
                out.add(new OpeningLog.Entry(rs.getString("id"), java.util.UUID.fromString(rs.getString("uuid")),
                        rs.getString("name"), rs.getString("crate"), rs.getString("reward"), rs.getString("reward_name"),
                        rs.getString("key_type"), rs.getLong("opened_at"), rs.getString("status")));
            }
        }
        return out;
    }

    private int count(PlayerMock p, Material m) {
        return InventoryUtil.count(p.getInventory(), s -> s.getType() == m);
    }

    @Test
    void cratesLoadWithChancesAndWeightedPicks() {
        assertEquals(3, plugin.catalog().all().size());
        Crate vote = plugin.catalog().get("vote");
        assertEquals(100, vote.totalWeight(), 0.0001);
        assertEquals(40.0, vote.chance(vote.reward("steak")), 0.0001);
        assertEquals(KeyMode.ANY, vote.keyMode());
        assertEquals(Animation.SHUFFLE, plugin.catalog().get("rare").animation());
        assertEquals(KeyMode.PHYSICAL, plugin.catalog().get("legendary").keyMode());
        RandomGenerator fixed = new RandomGenerator() {
            double[] values = {0.0, 0.5, 0.95, 0.995};
            int i;

            @Override
            public long nextLong() {
                return 0;
            }

            @Override
            public double nextDouble() {
                return values[i++];
            }
        };
        assertEquals("steak", vote.pick(fixed).id());
        assertEquals("iron", vote.pick(fixed).id());
        assertEquals("diamonds", vote.pick(fixed).id());
        assertEquals("rare-key", vote.pick(fixed).id());
        assertEquals(Material.TRIPWIRE_HOOK, vote.reward("rare-key").icon().getType());
        assertEquals(Material.COOKED_BEEF, vote.reward("steak").icon().getType());
    }

    @Test
    void physicalKeyOpensCrateBlockAndGivesPrizeOnce() throws Exception {
        PlayerMock p = join("Alice");
        Block block = crateBlock("vote", 0);
        server.dispatchCommand(server.getConsoleSender(), "crate givekey Alice vote 2 physical");
        ItemStack key = p.getInventory().getItem(0);
        assertNotNull(key);
        assertEquals("vote", plugin.crates().keyCrate(key));
        assertEquals(2, key.getAmount());
        assertTrue(drain(p).contains("You received 2 key(s)"));

        roll = 0.95; // diamonds
        p.getInventory().setItemInMainHand(key);
        PlayerInteractEvent e = click(p, block, Action.RIGHT_CLICK_BLOCK);
        assertTrue(e.isCancelled(), "the chest itself must not open");
        assertEquals(1, plugin.crates().physicalKeys(p, plugin.catalog().get("vote")));
        InventoryHolder holder = p.getOpenInventory().getTopInventory().getHolder();
        assertInstanceOf(OpeningMenu.class, holder);
        assertTrue(plugin.crates().isOpening(p.getUniqueId()));
        assertEquals(0, count(p, Material.DIAMOND), "nothing before the animation ends");

        // A second click while the animation runs is refused.
        click(p, block, Action.RIGHT_CLICK_BLOCK);
        assertEquals(1, plugin.crates().physicalKeys(p, plugin.catalog().get("vote")));

        server.getScheduler().performTicks(300);
        assertTrue(((OpeningMenu) holder).isDone());
        assertEquals(5, count(p, Material.DIAMOND));
        assertFalse(plugin.crates().isOpening(p.getUniqueId()));
        var top = p.getOpenInventory().getTopInventory();
        assertTrue(top == null || !(top.getHolder() instanceof OpeningMenu), "the menu closes at the end");
        assertTrue(drain(p).contains("You won 5 Diamonds"));
        // Closing after the end gives nothing more.
        ((OpeningMenu) holder).complete(p, true);
        assertEquals(5, count(p, Material.DIAMOND));
    }

    @Test
    void closingTheAnimationEarlyStillGivesThePrize() throws Exception {
        PlayerMock p = join("Alice");
        roll = 0.0; // steak
        plugin.crates().givePhysical(p, plugin.catalog().get("rare"), 1);
        roll = 0.4; // rare: diamond sword (35) / emeralds
        assertEquals(CrateService.OpenResult.STARTED, plugin.crates().open(p, plugin.catalog().get("rare"), null));
        assertInstanceOf(OpeningMenu.class, p.getOpenInventory().getTopInventory().getHolder());
        server.getScheduler().performTicks(3);
        p.closeInventory();
        assertEquals(32, count(p, Material.EMERALD));
        server.getScheduler().performTicks(300);
        assertEquals(32, count(p, Material.EMERALD));
    }

    @Test
    void virtualKeysAndNoKeyRefusal() throws Exception {
        PlayerMock p = join("Alice");
        Block block = crateBlock("vote", 0);
        Location before = p.getLocation().clone();
        click(p, block, Action.RIGHT_CLICK_BLOCK);
        assertTrue(drain(p).contains("You need a key"));

        server.dispatchCommand(server.getConsoleSender(), "crate givekey Alice vote 3 virtual");
        settle();
        assertEquals(3, plugin.crates().virtualKeys(p.getUniqueId(), "vote"));
        assertEquals(0, plugin.crates().physicalKeys(p, plugin.catalog().get("vote")));
        assertEquals("3", core.placeholders().resolve(p, "crates_keys_vote"));

        roll = 0.0;
        p.setSneaking(true); // sneak skips the animation
        p.performCommand("crate open vote");
        settle();
        assertEquals(2, plugin.crates().virtualKeys(p.getUniqueId(), "vote"));
        assertEquals(16, count(p, Material.COOKED_BEEF));

        // Physical-only crates ignore virtual keys.
        plugin.crates().giveVirtual(p.getUniqueId(), "legendary", 1);
        settle();
        assertEquals(CrateService.OpenResult.NO_KEY, plugin.crates().open(p, plugin.catalog().get("legendary"), null));

        // takekey can't go below zero; keys survive a reload from the database.
        server.dispatchCommand(server.getConsoleSender(), "crate takekey Alice vote 5");
        settle();
        assertEquals(2, plugin.crates().virtualKeys(p.getUniqueId(), "vote"));
        plugin.crates().forget(p.getUniqueId());
        plugin.crates().load(p.getUniqueId());
        settle();
        assertEquals(2, plugin.crates().virtualKeys(p.getUniqueId(), "vote"));
        assertNotNull(before);
    }

    @Test
    void fullInventoryKeepsTheKey() throws Exception {
        PlayerMock p = join("Alice");
        Crate vote = plugin.catalog().get("vote");
        plugin.crates().givePhysical(p, vote, 1);
        for (int i = 1; i < 36; i++) {
            p.getInventory().setItem(i, new ItemStack(Material.DIRT, 64));
        }
        roll = 0.0;
        CrateService.OpenResult r = plugin.crates().open(p, vote, null);
        assertEquals(CrateService.OpenResult.INVENTORY_FULL, r);
        assertEquals(1, plugin.crates().physicalKeys(p, vote));
    }

    @Test
    void keysCantBePlacedAndCrateBlocksCantBeBroken() throws Exception {
        PlayerMock p = join("Alice");
        Block block = crateBlock("vote", 0);
        ItemStack key = plugin.crates().keyItem(plugin.catalog().get("vote"), 1);
        Block target = world.getBlockAt(5, 64, 5);
        BlockPlaceEvent place = new BlockPlaceEvent(target, target.getState(), world.getBlockAt(5, 63, 5), key, p, true, EquipmentSlot.HAND);
        server.getPluginManager().callEvent(place);
        assertTrue(place.isCancelled());

        org.bukkit.event.block.BlockBreakEvent br = new org.bukkit.event.block.BlockBreakEvent(block, p);
        server.getPluginManager().callEvent(br);
        assertTrue(br.isCancelled());

        // Left-click previews with chances.
        click(p, block, Action.LEFT_CLICK_BLOCK);
        InventoryHolder holder = p.getOpenInventory().getTopInventory().getHolder();
        assertInstanceOf(PreviewMenu.class, holder);
        ItemStack first = p.getOpenInventory().getTopInventory().getItem(10);
        assertNotNull(first);
        assertEquals(Material.COOKED_BEEF, first.getType());
        String lore = first.lore().stream().map(TextFormatter::plain).reduce("", String::concat);
        assertTrue(lore.contains("40.0%"), lore);
    }

    @Test
    void adminEditingPersistsAndDeletedPrizesStayDeleted() throws Exception {
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        admin.performCommand("crate create mystery");
        assertNotNull(plugin.catalog().get("mystery"));
        admin.getInventory().setItemInMainHand(new ItemStack(Material.GOLDEN_APPLE, 3));
        admin.performCommand("crate addreward mystery apples 30");
        admin.getInventory().setItemInMainHand(new ItemStack(Material.ENDER_PEARL, 8));
        admin.performCommand("crate addreward mystery pearls 10");
        Crate mystery = plugin.catalog().get("mystery");
        assertEquals(2, mystery.rewards().size());
        assertEquals(75.0, mystery.chance(mystery.reward("apples")), 0.001);
        assertEquals(3, mystery.reward("apples").rewards().items().getFirst().getAmount());
        admin.performCommand("crate setweight mystery pearls 30");
        assertEquals(50.0, plugin.catalog().get("mystery").chance(plugin.catalog().get("mystery").reward("pearls")), 0.001);

        admin.performCommand("crate removereward vote steak");
        assertNull(plugin.catalog().get("vote").reward("steak"));
        Block block = crateBlock("mystery", 3);
        plugin.reload();
        assertNull(plugin.catalog().get("vote").reward("steak"), "a deleted bundled prize must not come back");
        assertEquals(2, plugin.catalog().get("mystery").rewards().size());
        assertEquals("mystery", plugin.catalog().at(block.getLocation()).id());
        assertNotNull(plugin.catalog().removeBlock(block.getLocation()));
        assertNull(plugin.catalog().at(block.getLocation()));
    }

    @Test
    void openingsAreLoggedAndCountedInStatistics() throws Exception {
        PlayerMock p = join("Alice");
        p.setSneaking(true); // skip the animation
        Crate vote = plugin.catalog().get("vote");
        plugin.crates().givePhysical(p, vote, 3);
        roll = 0.0;
        plugin.crates().open(p, vote, null); // steak
        plugin.crates().open(p, vote, null); // steak
        roll = 0.95;
        plugin.crates().open(p, vote, null); // diamonds
        settle();
        var all = rows("crate = 'vote'");
        assertEquals(3, all.size());
        assertTrue(all.stream().allMatch(r -> r.status().equals(OpeningLog.GIVEN) && r.key().equals("physical")), all.toString());
        var stats = plugin.crates().log().stats("vote").get(5, TimeUnit.SECONDS);
        assertEquals(3, stats.opens());
        assertEquals(1, stats.players());
        assertEquals(2, stats.wins().get("steak"));
        assertEquals(1, stats.wins().get("diamonds"));

        // Menu: list of crates, then one crate's prizes.
        p.setOp(true);
        p.performCommand("crate stats");
        assertInstanceOf(dev.nexus.crates.menu.StatsMenu.class, holder(p));
        settle();
        clickItem(p, "Vote Crate");
        settle();
        var menu = (dev.nexus.crates.menu.StatsMenu) holder(p);
        assertTrue(menu.loaded());
        var inv = p.getOpenInventory().getTopInventory();
        String lore = "";
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains("16 Steak")) {
                lore = inv.getItem(i).lore().stream().map(TextFormatter::plain).reduce("", (a, b) -> a + b + "\n");
            }
        }
        assertTrue(lore.contains("Won: 2 times") && lore.contains("66.7%") && lore.contains("chance 40.0%"), lore);
        String info = inv.getItem(4).lore().stream().map(TextFormatter::plain).reduce("", (a, b) -> a + b + "\n");
        assertTrue(info.contains("Opened: 3 times") && info.contains("1. Alice - 3"), info);

        // Console: chat output.
        var console = server.getConsoleSender();
        server.dispatchCommand(console, "crate stats vote");
        settle();
        StringBuilder out = new StringBuilder();
        Component c;
        while ((c = console.nextComponentMessage()) != null) {
            out.append(TextFormatter.plain(c)).append('\n');
        }
        assertTrue(out.toString().contains("3 opened by 1 players") && out.toString().contains("16 Steak: 2x"), out.toString());
        // Players without the permission can't see statistics.
        PlayerMock bob = join("Bob");
        bob.performCommand("crate stats");
        assertFalse(holder(bob) instanceof dev.nexus.crates.menu.StatsMenu);
    }

    @Test
    void interruptedOpeningIsDeliveredOnceOnTheNextJoin() throws Exception {
        PlayerMock p = join("Alice");
        long old = System.currentTimeMillis() - 120_000;
        var log = plugin.crates().log();
        log.insert(new OpeningLog.Entry("11111111-1111-1111-1111-111111111111", p.getUniqueId(), "Alice", "vote", "diamonds",
                "5 Diamonds", "virtual", old, OpeningLog.PENDING)).get(5, TimeUnit.SECONDS);
        log.insert(new OpeningLog.Entry("22222222-2222-2222-2222-222222222222", p.getUniqueId(), "Alice", "vote", "gone",
                "Gone", "virtual", old, OpeningLog.PENDING)).get(5, TimeUnit.SECONDS);
        // An opening that started a moment ago (maybe still running on another server) is left alone.
        log.insert(new OpeningLog.Entry("33333333-3333-3333-3333-333333333333", p.getUniqueId(), "Alice", "vote", "iron",
                "Iron", "virtual", System.currentTimeMillis(), OpeningLog.PENDING)).get(5, TimeUnit.SECONDS);

        plugin.crates().recover(p);
        settle();
        assertEquals(5, count(p, Material.DIAMOND));
        assertTrue(drain(p).contains("was interrupted"));
        assertEquals(OpeningLog.GIVEN, rows("id = '11111111-1111-1111-1111-111111111111'").getFirst().status());
        assertEquals(OpeningLog.MISSING, rows("id = '22222222-2222-2222-2222-222222222222'").getFirst().status());
        assertEquals(OpeningLog.PENDING, rows("id = '33333333-3333-3333-3333-333333333333'").getFirst().status());
        assertEquals(0, count(p, Material.IRON_INGOT));

        // Again (another join, or two servers at once): nothing more.
        plugin.crates().recover(p);
        plugin.crates().recover(p);
        settle();
        assertEquals(5, count(p, Material.DIAMOND));

        // The join listener runs it after recover-delay-ticks.
        log.insert(new OpeningLog.Entry("44444444-4444-4444-4444-444444444444", p.getUniqueId(), "Alice", "vote", "steak",
                "Steak", "physical", old, OpeningLog.PENDING)).get(5, TimeUnit.SECONDS);
        PlayerMock again = server.addPlayer("Bob");
        log.insert(new OpeningLog.Entry("55555555-5555-5555-5555-555555555555", again.getUniqueId(), "Bob", "vote", "steak",
                "Steak", "physical", old, OpeningLog.PENDING)).get(5, TimeUnit.SECONDS);
        server.getPluginManager().callEvent(new org.bukkit.event.player.PlayerJoinEvent(again, (Component) null));
        settle();
        server.getScheduler().performTicks(100);
        settle();
        assertEquals(16, count(again, Material.COOKED_BEEF));
        // Alice's own join (100 ticks ago now) delivered her new row too, and nothing twice.
        assertEquals(16, count(p, Material.COOKED_BEEF));
        assertEquals(5, count(p, Material.DIAMOND));
    }

    @Test
    void aRunningAnimationIsPendingUntilThePrizeIsGiven() throws Exception {
        PlayerMock p = join("Alice");
        Crate vote = plugin.catalog().get("vote");
        plugin.crates().givePhysical(p, vote, 1);
        roll = 0.95;
        plugin.crates().open(p, vote, null);
        settle();
        assertEquals(OpeningLog.PENDING, rows("uuid = '" + p.getUniqueId() + "'").getFirst().status());
        OpeningMenu menu = (OpeningMenu) holder(p);
        server.getScheduler().performTicks(400);
        settle();
        assertTrue(menu.isDone());
        assertEquals(OpeningLog.GIVEN, rows("uuid = '" + p.getUniqueId() + "'").getFirst().status());
        menu.complete(p, true);
        plugin.crates().recover(p);
        settle();
        assertEquals(5, count(p, Material.DIAMOND), "given exactly once");
    }

    @Test
    void editorMenuCreatesAndEditsCrates() throws Exception {
        PlayerMock admin = join("Admin");
        admin.setOp(true);
        admin.performCommand("crate editor");
        assertInstanceOf(dev.nexus.crates.menu.editor.CrateListEditorMenu.class, holder(admin));
        clickItem(admin, "Create a crate");
        assertTrue(core.chatInput().submit(admin, "Bad Id!"));
        settle();
        assertTrue(drain(admin).contains("isn't valid"));
        clickItem(admin, "Create a crate");
        assertTrue(core.chatInput().submit(admin, "loot"));
        settle();
        server.getScheduler().performTicks(2);
        assertNotNull(plugin.catalog().get("loot"));
        assertInstanceOf(dev.nexus.crates.menu.editor.CrateEditorMenu.class, holder(admin));

        clickItem(admin, "Key type: any");
        assertEquals(KeyMode.PHYSICAL, plugin.catalog().get("loot").keyMode());
        clickItem(admin, "Animation: roll");
        assertEquals(Animation.SHUFFLE, plugin.catalog().get("loot").animation());
        clickItem(admin, "Preview:");
        assertFalse(plugin.catalog().get("loot").preview());
        admin.getInventory().setItemInMainHand(new ItemStack(Material.BEACON));
        clickItem(admin, "Icon");
        assertEquals(Material.BEACON, plugin.catalog().get("loot").icon().getType());
        clickItem(admin, "Rename");
        assertTrue(core.chatInput().submit(admin, "<gold>Loot Box"));
        settle();
        server.getScheduler().performTicks(2);
        assertEquals("<gold>Loot Box", plugin.catalog().get("loot").displayName());
        clickItem(admin, "Permission");
        assertTrue(core.chatInput().submit(admin, "server.loot"));
        settle();
        server.getScheduler().performTicks(2);
        assertEquals("server.loot", plugin.catalog().get("loot").permission());

        // Prizes: add the held item, then edit it.
        clickItem(admin, "Prizes (0)");
        ItemStack sword = new ItemStack(Material.NETHERITE_SWORD);
        sword.editMeta(m -> m.displayName(Component.text("Excalibur")));
        admin.getInventory().setItemInMainHand(sword);
        clickItem(admin, "Add held item");
        admin.getInventory().setItemInMainHand(new ItemStack(Material.DIAMOND, 4));
        clickItem(admin, "Add held item");
        Crate loot = plugin.catalog().get("loot");
        assertEquals(2, loot.rewards().size());
        assertEquals("Excalibur", TextFormatter.plain(loot.reward("netherite-sword").rewards().items().getFirst().getItemMeta().displayName()),
                "the exact item is saved");
        clickItem(admin, "4x Diamond");
        assertInstanceOf(dev.nexus.crates.menu.editor.RewardEditorMenu.class, holder(admin));
        clickItem(admin, "Weight +10");
        clickItem(admin, "Weight +10");
        clickItem(admin, "Weight -10");
        clickItem(admin, "Weight +1");
        assertEquals(21.0, plugin.catalog().get("loot").reward("diamond").weight(), 0.001);
        clickItem(admin, "Weight:");
        assertTrue(core.chatInput().submit(admin, "30"));
        settle();
        server.getScheduler().performTicks(2);
        assertEquals(75.0, plugin.catalog().get("loot").chance(plugin.catalog().get("loot").reward("diamond")), 0.001);
        clickItem(admin, "Rarity:");
        assertEquals("uncommon", plugin.catalog().get("loot").reward("diamond").rarity());
        clickItem(admin, "Broadcast:");
        assertTrue(plugin.catalog().get("loot").reward("diamond").broadcast());
        admin.getInventory().setItemInMainHand(new ItemStack(Material.DIAMOND_BLOCK));
        clickItem(admin, "Icon");
        assertEquals(Material.DIAMOND_BLOCK, plugin.catalog().get("loot").reward("diamond").icon().getType());
        clickItem(admin, "Remove prize");
        clickItem(admin, "Confirm");
        assertNull(plugin.catalog().get("loot").reward("diamond"));

        // Saved to crates.yml: survives a reload.
        plugin.reload();
        loot = plugin.catalog().get("loot");
        assertEquals(1, loot.rewards().size());
        assertEquals(KeyMode.PHYSICAL, loot.keyMode());
        assertEquals("server.loot", loot.permission());

        // Delete.
        admin.performCommand("crate editor loot");
        clickItem(admin, "Delete crate");
        clickItem(admin, "Confirm");
        assertNull(plugin.catalog().get("loot"));
        assertInstanceOf(dev.nexus.crates.menu.editor.CrateListEditorMenu.class, holder(admin));

        // Players without the edit permission can't use it.
        PlayerMock bob = join("Bob");
        bob.performCommand("crate editor");
        assertFalse(holder(bob) instanceof dev.nexus.crates.menu.editor.CrateListEditorMenu);
    }

    @Test
    void aOnceOnlyVaultOpensOneTimePerPlayerEvenAfterRejoining() throws Exception {
        PlayerMock p = join("Alice");
        Crate vault = vault("once", "limits.once", true, p);
        assertEquals(CrateService.OpenResult.STARTED, plugin.crates().open(p, vault, null));
        settle();
        assertEquals(CrateService.OpenResult.ALREADY_OPENED, plugin.crates().open(p, vault, null));
        plugin.crates().forget(p.getUniqueId());
        assertEquals(CrateService.OpenResult.LOADING, plugin.crates().open(p, vault, null), "unknown history never opens");
        plugin.crates().load(p.getUniqueId());
        settle();
        assertEquals(CrateService.OpenResult.ALREADY_OPENED, plugin.crates().open(p, vault, null));
        assertEquals(2, plugin.crates().physicalKeys(p, vault), "a refused opening keeps the key");
    }

    @Test
    void aCooldownVaultRefusesUntilTheTimeHasPassed() throws Exception {
        PlayerMock p = join("Alice");
        Crate vault = vault("daily", "limits.cooldown-minutes", 60, p);
        assertEquals(CrateService.OpenResult.STARTED, plugin.crates().open(p, vault, null));
        settle();
        assertEquals(CrateService.OpenResult.COOLDOWN, plugin.crates().open(p, vault, null));
        long left = plugin.crates().lockedMillis(p, vault);
        assertTrue(left > 3_500_000 && left <= 3_600_000, "about an hour: " + left);
        assertEquals(0, plugin.crates().openMany(p, vault, 3).get(5, TimeUnit.SECONDS).opened());
    }

    /** An instant crate with one prize, limited, and three of its keys in the player's inventory. */
    private Crate vault(String id, String limit, Object value, PlayerMock p) throws Exception {
        server.dispatchCommand(server.getConsoleSender(), "crate create " + id);
        plugin.catalog().setCrateValue(id, "animation", "instant");
        plugin.catalog().setCrateValue(id, limit, value);
        p.setOp(true);
        p.getInventory().setItemInMainHand(new ItemStack(Material.IRON_INGOT));
        server.dispatchCommand(p, "crate addreward " + id + " iron 1");
        settle();
        Crate crate = plugin.catalog().get(id);
        assertFalse(crate.rewards().isEmpty(), "the vault has a prize");
        p.getInventory().clear();
        server.dispatchCommand(server.getConsoleSender(), "crate givekey Alice " + id + " 3 physical");
        p.setOp(false);
        return crate;
    }
}
