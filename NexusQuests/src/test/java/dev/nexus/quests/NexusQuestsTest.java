package dev.nexus.quests;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.core.util.InventoryUtil;
import dev.nexus.quests.menu.QuestListMenu;
import dev.nexus.quests.menu.QuestsMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Ageable;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Zombie;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.EquipmentSlot;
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

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NexusQuestsTest {

    private ServerMock server;
    private NexusCore core;
    private NexusQuests plugin;
    private TestEconomy economy;
    private World world;
    private final AtomicLong now = new AtomicLong();

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        world = server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = new TestEconomy();
        core.economy().setProvider(economy);
        plugin = MockBukkit.load(NexusQuests.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        // Wednesday 14 January 2026, noon.
        now.set(LocalDate.of(2026, 1, 14).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli());
        plugin.quests().setClock(now::get);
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

    private void allQuests() {
        plugin.settingsFile().set("daily.count", 0);
        plugin.settingsFile().set("weekly.count", 0);
        plugin.settingsFile().save();
        plugin.reload();
    }

    private PlayerMock join(String name) throws Exception {
        PlayerMock p = server.addPlayer(name);
        p.setGameMode(GameMode.SURVIVAL);
        settle();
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

    private static String lore(ItemStack item) {
        if (item == null || item.getItemMeta() == null || item.getItemMeta().lore() == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        item.getItemMeta().lore().forEach(c -> sb.append(TextFormatter.plain(c)).append('\n'));
        return sb.toString();
    }

    private void click(PlayerMock p, String text) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, i);
                server.getScheduler().performTicks(1);
                return;
            }
        }
        throw new AssertionError("no item named " + text);
    }

    private PlayerQuests data(PlayerMock p) {
        return plugin.quests().data(p.getUniqueId());
    }

    private QuestProgress progress(PlayerMock p, String quest) {
        return plugin.quests().progress(data(p), plugin.catalog().get(quest));
    }

    private void kill(PlayerMock p, EntityType type) {
        Zombie z = (Zombie) world.spawnEntity(new Location(world, 0, 64, 0), type);
        z.setKiller(p);
        server.getPluginManager().callEvent(new EntityDeathEvent(z, DamageSource.builder(DamageType.GENERIC).build(), new ArrayList<>()));
    }

    private void breakBlock(PlayerMock p, Block b) {
        server.getPluginManager().callEvent(new BlockBreakEvent(b, p));
    }

    @Test
    void assignsDailyAndWeeklyQuestsAndKeepsThem() throws Exception {
        PlayerMock p = join("Alice");
        assertEquals(3, data(p).assigned(QuestCategory.DAILY).size());
        assertEquals(2, data(p).assigned(QuestCategory.WEEKLY).size());
        assertEquals(3, plugin.quests().active(p, QuestCategory.PERMANENT).size(), "only unlocked side quests (getting-started, explorer, quest-master)");
        List<String> daily = data(p).assigned(QuestCategory.DAILY);
        p.disconnect();
        settle();
        assertEquals(null, plugin.quests().data(p.getUniqueId()), "unloaded on quit");
        // Load the same player's data again from the database.
        var future = plugin.quests().load(p.getUniqueId());
        settle();
        assertEquals(daily, future.getNow(null).assigned(QuestCategory.DAILY));
    }

    @Test
    void checklistListsDailyAndWeeklyQuestsAndClaimsFinishedOnes() throws Exception {
        allQuests();
        PlayerMock p = join("Alice");
        var provider = server.getServicesManager().load(dev.nexus.core.checklist.ChecklistProvider.class);
        assertEquals("quests", provider.id());
        var before = provider.entries(p);
        assertFalse(before.isEmpty());
        assertTrue(before.stream().noneMatch(e -> e.state() == dev.nexus.core.checklist.ChecklistEntry.State.READY));
        for (int i = 0; i < 15; i++) {
            kill(p, EntityType.ZOMBIE);
        }
        assertTrue(provider.entries(p).stream().anyMatch(e -> e.id().equals("zombie-hunter")
                && e.state() == dev.nexus.core.checklist.ChecklistEntry.State.READY));
        var claim = provider.claimAll(p);
        assertTrue(claim.claimed() >= 1);
        assertTrue(claim.money() >= 150.0);
        assertEquals(0, provider.claimAll(p).claimed(), "nothing is claimed twice");
        assertTrue(provider.entries(p).stream().anyMatch(e -> e.id().equals("zombie-hunter")
                && e.state() == dev.nexus.core.checklist.ChecklistEntry.State.DONE));
    }

    @Test
    void killProgressCompletionAndClaim() throws Exception {
        allQuests();
        PlayerMock p = join("Alice");
        for (int i = 0; i < 14; i++) {
            kill(p, EntityType.ZOMBIE);
        }
        assertEquals(14, progress(p, "zombie-hunter").count(0));
        assertFalse(progress(p, "zombie-hunter").isCompleted());
        kill(p, EntityType.HUSK);
        assertTrue(progress(p, "zombie-hunter").isCompleted());
        assertTrue(drain(p).contains("Quest completed: Zombie hunter"));
        kill(p, EntityType.ZOMBIE);
        assertEquals(15, progress(p, "zombie-hunter").count(0), "capped at the goal");
        assertEquals(15, progress(p, "monster-slayer").count(0), "zombies count for the weekly quest too (husks don't)");

        assertTrue(run(p, "quests claim zombie-hunter").contains("You claimed the reward"));
        assertEquals(150.0, economy.balances.get(p.getUniqueId()), 0.001);
        assertTrue(run(p, "quests claim zombie-hunter").contains("already claimed"));
        assertTrue(run(p, "quests claim stone-miner").contains("isn't completed"));
    }

    @Test
    void miningFarmingAndPlacedBlocks() throws Exception {
        allQuests();
        PlayerMock p = join("Alice");
        Block stone = world.getBlockAt(5, 60, 5);
        stone.setType(Material.STONE);
        breakBlock(p, stone);
        assertEquals(1, progress(p, "stone-miner").count(0));

        // A block the player placed doesn't count when broken.
        Block placed = world.getBlockAt(6, 60, 5);
        placed.setType(Material.STONE);
        server.getPluginManager().callEvent(new BlockPlaceEvent(placed, placed.getState(), world.getBlockAt(6, 59, 5),
                ItemStack.of(Material.STONE), p, true, EquipmentSlot.HAND));
        breakBlock(p, placed);
        assertEquals(1, progress(p, "stone-miner").count(0));

        // Only fully grown wheat counts as a harvest.
        Block wheat = world.getBlockAt(7, 60, 5);
        wheat.setType(Material.WHEAT);
        breakBlock(p, wheat);
        assertEquals(0, progress(p, "wheat-harvest").count(0));
        Ageable age = (Ageable) Material.WHEAT.createBlockData();
        age.setAge(age.getMaximumAge());
        wheat.setBlockData(age);
        breakBlock(p, wheat);
        assertEquals(1, progress(p, "wheat-harvest").count(0));

        // Creative mode doesn't count.
        p.setGameMode(GameMode.CREATIVE);
        stone.setType(Material.STONE);
        breakBlock(p, stone);
        assertEquals(1, progress(p, "stone-miner").count(0));
    }

    @Test
    void permanentChainsAndMultiObjective() throws Exception {
        allQuests();
        PlayerMock p = join("Alice");
        Quest start = plugin.catalog().get("getting-started");
        assertFalse(plugin.quests().active(p, QuestCategory.PERMANENT).contains(plugin.catalog().get("iron-age")));
        plugin.quests().track(p, ObjectiveType.MINE, "OAK_LOG", 16);
        plugin.quests().track(p, ObjectiveType.CRAFT, "CRAFTING_TABLE", 1);
        assertFalse(progress(p, "getting-started").isCompleted(), "all objectives are needed");
        plugin.quests().track(p, ObjectiveType.CRAFT, "STONE_PICKAXE", 1);
        assertTrue(progress(p, "getting-started").isCompleted());
        assertTrue(plugin.quests().active(p, QuestCategory.PERMANENT).contains(plugin.catalog().get("iron-age")),
                "completing a quest unlocks the next");
        assertEquals("Craft 1 crafting table", plugin.quests().objectiveText(start.objectives().get(1)));
        assertEquals("Chop logs", plugin.quests().objectiveText(start.objectives().get(0)));
    }

    @Test
    void dailyResetsAtMidnightWeeklyOnMonday() throws Exception {
        allQuests();
        PlayerMock p = join("Alice");
        plugin.quests().track(p, ObjectiveType.KILL, "ZOMBIE", 5);
        plugin.quests().track(p, ObjectiveType.KILL, "SKELETON", 5);
        assertEquals(5, progress(p, "zombie-hunter").count(0));
        now.addAndGet(13 * 3_600_000L); // Thursday 01:00
        assertEquals(0, progress(p, "zombie-hunter").count(0), "daily progress resets");
        assertEquals(10, progress(p, "monster-slayer").count(0), "weekly keeps going");
        assertTrue(drain(p).contains("New quests"));
        now.addAndGet(4 * 86_400_000L); // Monday 01:00
        assertEquals(0, progress(p, "monster-slayer").count(0), "weekly resets on Monday");
        assertTrue(plugin.quests().untilReset(QuestCategory.DAILY) <= 23 * 3_600_000L);
    }

    @Test
    void menusShowProgressAndClaim() throws Exception {
        allQuests();
        PlayerMock p = join("Alice");
        plugin.quests().track(p, ObjectiveType.FISH, "COD", 8);
        run(p, "quests");
        assertInstanceOf(QuestsMenu.class, holder(p));
        click(p, "Daily quests");
        QuestListMenu list = assertInstanceOf(QuestListMenu.class, holder(p));
        assertEquals(QuestCategory.DAILY, list.category());
        click(p, "Zombie hunter");
        assertTrue(drain(p).isEmpty(), "clicking an unfinished quest does nothing");
        click(p, "Angler");
        assertTrue(drain(p).contains("You claimed the reward for Angler"));
        assertTrue(name(top(p).getItem(slotOf(p, "Angler"))).contains("done"));
        click(p, "Back");
        click(p, "Side quests");
        assertTrue(slotOf(p, "Getting started") >= 0);
        int locked = slotOf(p, "Iron age");
        assertTrue(locked >= 0, "locked quests are shown (menus.show-locked)");
        assertTrue(name(top(p).getItem(locked)).contains("🔒"));
        assertTrue(lore(top(p).getItem(locked)).contains("first"), "says which quest unlocks it");
        assertFalse(plugin.quests().unlocked(p, data(p), plugin.catalog().get("iron-age")));
    }

    private static int slotOf(PlayerMock p, String text) {
        Inventory inv = top(p);
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(text)) {
                return i;
            }
        }
        return -1;
    }

    @Test
    void autoClaimFullInventoryAndPersistence() throws Exception {
        allQuests();
        PlayerMock p = join("Alice");
        for (int i = 0; i < 36; i++) {
            p.getInventory().setItem(i, ItemStack.of(Material.DIRT, 64));
        }
        plugin.quests().track(p, ObjectiveType.KILL, "SKELETON", 10);
        assertTrue(run(p, "quests claim skeleton-sweep").contains("Make room"));
        p.getInventory().clear();
        assertTrue(run(p, "quests claim skeleton-sweep").contains("You claimed"));
        assertEquals(32, InventoryUtil.count(p.getInventory(), ItemStack.of(Material.ARROW)));

        plugin.settingsFile().set("rewards.auto-claim", true);
        plugin.settingsFile().save();
        plugin.reload();
        plugin.quests().track(p, ObjectiveType.FISH, "SALMON", 8);
        assertTrue(progress(p, "angler").isClaimed(), "auto-claimed");

        plugin.quests().track(p, ObjectiveType.KILL, "ZOMBIE", 3);
        plugin.quests().flushAll();
        settle();
        List<QuestRepository.Row> rows = new QuestRepository(core.database())
                .load(p.getUniqueId(), List.of(plugin.quests().dailyKey())).get(5, TimeUnit.SECONDS);
        assertTrue(rows.stream().anyMatch(r -> r.quest().equals("zombie-hunter") && r.progress().equals("3")));
        assertTrue(rows.stream().anyMatch(r -> r.quest().equals("angler") && r.claimed()));
    }

    @Test
    void adminAndConsoleCommands() throws Exception {
        PlayerMock p = join("Alice");
        ConsoleCommandSenderMock console = server.getConsoleSender();
        server.dispatchCommand(console, "quests complete Alice diamonds");
        assertTrue(TextFormatter.plain(console.nextComponentMessage()).contains("Completed"));
        assertTrue(progress(p, "diamonds").isCompleted());
        server.dispatchCommand(console, "quests reset Alice diamonds");
        settle();
        assertFalse(progress(p, "diamonds").isCompleted());
        List<String> before = data(p).assigned(QuestCategory.DAILY);
        server.dispatchCommand(console, "quests reroll Alice");
        settle();
        assertEquals(3, data(p).assigned(QuestCategory.DAILY).size());
        assertTrue(before.size() == 3);
        String list = run(p, "quests list");
        assertTrue(list.contains("Daily quests (3)") && list.contains("Side quests"), list);
        assertTrue(run(p, "quests reroll Alice").contains("permission"));
        server.dispatchCommand(console, "quests reload");
        assertTrue(drain(console).contains("19 quests"));
        assertTrue(server.getCommandMap().getCommand("quests").tabComplete(p, "quests", new String[]{"claim", ""}).size() >= 5);
    }

    private static String drain(ConsoleCommandSenderMock console) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = console.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    @Test
    void visitObjectivesAreIndexedByWorld() {
        assertTrue(plugin.catalog().hasVisits());
        assertFalse(plugin.catalog().visitsIn("world").isEmpty(), "the example quest visits the world centre");
        assertTrue(plugin.catalog().visitsIn("no_such_world").isEmpty());
        plugin.catalog().visitsIn("WORLD").forEach(v -> assertEquals("world", v.area().world().toLowerCase()));
    }
}
