package dev.nexus.loot;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.loot.menu.NeedGreedMenu;
import dev.nexus.loot.menu.PoolMenu;
import dev.nexus.loot.menu.PreviewMenu;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

class NexusLootTest {

    private ServerMock server;
    private NexusCore core;
    private NexusLoot plugin;
    private LootService loot;

    private static final String TABLES = """
            tables:
              one-coal:
                rolls: 1
                entries:
                  coal: { weight: 1, reward: { items: [ { material: COAL } ] } }
              pile:
                rolls: 1
                distribution: round_robin
                guaranteed:
                  a: { reward: { items: [ { material: DIAMOND } ] } }
                  b: { reward: { items: [ { material: EMERALD } ] } }
                  c: { reward: { items: [ { material: GOLD_INGOT } ] } }
                entries:
                  nothing: { weight: 1, reward: { money: 1 } }
              pool:
                rolls: 1
                distribution: shared_pool
                guaranteed:
                  a: { reward: { items: [ { material: DIAMOND } ] } }
                  b: { reward: { items: [ { material: EMERALD } ] } }
                entries:
                  nothing: { weight: 1, reward: { money: 1 } }
              duel:
                rolls: 1
                distribution: need_greed
                guaranteed:
                  a: { reward: { items: [ { material: NETHERITE_SWORD } ] } }
                entries:
                  nothing: { weight: 1, reward: { money: 1 } }
              personal:
                rolls: 1
                distribution: personal
                entries:
                  coal: { weight: 1, reward: { items: [ { material: COAL } ] } }
            """;

    @BeforeEach
    void setUp() throws Exception {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        core.economy().setProvider(new Eco());
        plugin = MockBukkit.load(NexusLoot.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        loot = plugin.loot();
        org.bukkit.configuration.file.YamlConfiguration y = new org.bukkit.configuration.file.YamlConfiguration();
        y.loadFromString(TABLES);
        loot.update(loot.settings(), TableLoader.load(y.getConfigurationSection("tables"), plugin.getLogger()));
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    /** Minimal economy so money rewards have somewhere to go. */
    static final class Eco implements dev.nexus.core.economy.EconomyProvider {
        final Map<UUID, Double> bal = new java.util.concurrent.ConcurrentHashMap<>();

        public String name() {
            return "test";
        }

        public boolean isEnabled() {
            return true;
        }

        public double getBalance(org.bukkit.OfflinePlayer p) {
            return bal.getOrDefault(p.getUniqueId(), 0.0);
        }

        public boolean has(org.bukkit.OfflinePlayer p, double a) {
            return getBalance(p) >= a;
        }

        public dev.nexus.core.economy.EconomyResult withdraw(org.bukkit.OfflinePlayer p, double a) {
            return dev.nexus.core.economy.EconomyResult.ok(a, bal.merge(p.getUniqueId(), -a, Double::sum));
        }

        public dev.nexus.core.economy.EconomyResult deposit(org.bukkit.OfflinePlayer p, double a) {
            return dev.nexus.core.economy.EconomyResult.ok(a, bal.merge(p.getUniqueId(), a, Double::sum));
        }

        public String format(double a) {
            return String.valueOf(a);
        }

        public int fractionalDigits() {
            return 2;
        }
    }

    private void settle() {
        assertTrue(core.database().awaitQueued(5000));
        server.getScheduler().performTicks(3);
    }

    /** Polls (with real sleeps) for a future that completes on an async thread. */
    private <T> T asyncResult(CompletableFuture<T> f) {
        for (int i = 0; i < 250 && !f.isDone(); i++) {
            settle();
            if (!f.isDone()) {
                try {
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
        return result(f);
    }

    private <T> T result(CompletableFuture<T> f) {
        for (int i = 0; i < 8 && !f.isDone(); i++) {
            settle();
        }
        assertTrue(f.isDone());
        return f.join();
    }

    private PlayerMock join(String name) {
        PlayerMock p = server.addPlayer(name);
        settle();
        settle();
        return p;
    }

    private static int count(PlayerMock p, Material m) {
        int n = 0;
        for (ItemStack i : p.getInventory().getContents()) {
            if (i != null && i.getType() == m) {
                n += i.getAmount();
            }
        }
        return n;
    }

    private static String name(ItemStack item) {
        return item == null || item.getItemMeta() == null || item.getItemMeta().displayName() == null ? ""
                : TextFormatter.plain(item.getItemMeta().displayName());
    }

    private static String drain(PlayerMock p) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = p.nextComponentMessage()) != null) {
            sb.append(TextFormatter.plain(c)).append('\n');
        }
        return sb.toString();
    }

    @Test
    void tablesLoadAndRollForAPlayer() {
        PlayerMock a = join("Alice");
        LootResult r = loot.roll("one-coal", loot.context(a));
        assertEquals(List.of("coal"), r.entries());
        loot.give(a, r);
        assertEquals(1, count(a, Material.COAL));
        assertTrue(loot.roll("missing", loot.context(a)).isEmpty());
    }

    @Test
    void aKeyedRollHappensOnlyOnceAndCanBeRetriedAfterARelease() {
        PlayerMock a = join("Alice");
        var first = asyncResult(loot.rollOnce("boss-1/alice", "one-coal", loot.context(a)));
        assertFalse(first.replayed());
        assertEquals(1, first.bundle().items().size());
        var second = asyncResult(loot.rollOnce("boss-1/alice", "one-coal", loot.context(a)));
        assertTrue(second.replayed());
        assertTrue(second.isEmpty(), "a retried event does not roll twice");
        loot.releaseKey("boss-1/alice");
        assertFalse(asyncResult(loot.rollOnce("boss-1/alice", "one-coal", loot.context(a))).replayed());
    }

    @Test
    void personalModeRollsForEveryone() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        loot.distribute("personal", List.of(a, b), null);
        assertEquals(1, count(a, Material.COAL));
        assertEquals(1, count(b, Material.COAL));
    }

    @Test
    void roundRobinSharesOneRollAndRotatesBetweenRolls() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        loot.distribute("pile", List.of(a, b), null);
        assertEquals(3, count(a, Material.DIAMOND) + count(a, Material.EMERALD) + count(a, Material.GOLD_INGOT)
                + count(b, Material.DIAMOND) + count(b, Material.EMERALD) + count(b, Material.GOLD_INGOT), "three items in total");
        assertEquals(1, count(a, Material.DIAMOND));
        assertEquals(1, count(b, Material.EMERALD));
        assertEquals(1, count(a, Material.GOLD_INGOT), "alice, bob, alice");
        loot.distribute("pile", List.of(a, b), null);
        assertEquals(1, count(b, Material.DIAMOND), "the next roll starts with bob");
    }

    @Test
    void sharedPoolLetsTheFirstClickTakeAnItem() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        loot.distribute("pool", List.of(a, b), null);
        settle();
        assertInstanceOf(PoolMenu.class, a.getOpenInventory().getTopInventory().getHolder());
        assertInstanceOf(PoolMenu.class, b.getOpenInventory().getTopInventory().getHolder());
        Inventory inv = a.getOpenInventory().getTopInventory();
        int diamondSlot = -1;
        for (int i = 0; i < inv.getSize(); i++) {
            if (inv.getItem(i) != null && inv.getItem(i).getType() == Material.DIAMOND) {
                diamondSlot = i;
            }
        }
        assertTrue(diamondSlot >= 0);
        a.simulateInventoryClick(a.getOpenInventory(), ClickType.LEFT, diamondSlot);
        assertEquals(1, count(a, Material.DIAMOND));
        // Bob clicks the same slot afterwards (his menu was refreshed, so the slot is empty or holds the other item)
        b.simulateInventoryClick(b.getOpenInventory(), ClickType.LEFT, diamondSlot);
        assertEquals(0, count(b, Material.DIAMOND), "the diamond exists once");
        assertTrue(name(b.getOpenInventory().getTopInventory().getItem(diamondSlot)).contains("Taken"), "the slot stays, marked as taken");
        // the emerald is the only thing left; once taken the pool ends
        Inventory inv2 = b.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv2.getSize(); i++) {
            if (inv2.getItem(i) != null && inv2.getItem(i).getType() == Material.EMERALD) {
                b.simulateInventoryClick(b.getOpenInventory(), ClickType.LEFT, i);
                break;
            }
        }
        assertEquals(1, count(b, Material.EMERALD));
        assertNull(b.getOpenInventory().getTopInventory(), "the pool is closed once everything is taken");
    }

    @Test
    void unclaimedPoolItemsAreHandedOutWhenTimeRunsOut() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        loot.distribute("pool", List.of(a, b), null);
        server.getScheduler().performTicks(20L * 130);
        assertEquals(1, count(a, Material.DIAMOND) + count(b, Material.DIAMOND));
        assertEquals(1, count(a, Material.EMERALD) + count(b, Material.EMERALD));
        assertEquals(2, java.util.stream.IntStream.of(count(a, Material.DIAMOND) + count(a, Material.EMERALD),
                count(b, Material.DIAMOND) + count(b, Material.EMERALD)).sum());
    }

    @Test
    void needGreedGivesTheSwordToTheNeeder() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        loot.distribute("duel", List.of(a, b), null);
        settle();
        assertInstanceOf(NeedGreedMenu.class, a.getOpenInventory().getTopInventory().getHolder());
        var run = ((NeedGreedMenu) a.getOpenInventory().getTopInventory().getHolder()).run();
        click(a, "Greed");
        click(b, "Need");
        settle();
        assertEquals(1, count(b, Material.NETHERITE_SWORD));
        assertEquals(0, count(a, Material.NETHERITE_SWORD));
        assertTrue(drain(a).contains("Bob"), "everybody is told who won");
    }

    @Test
    void needGreedWithNoVotesGoesToSomeoneAfterTheTimeout() {
        PlayerMock a = join("Alice");
        PlayerMock b = join("Bob");
        loot.distribute("duel", List.of(a, b), null);
        server.getScheduler().performTicks(20L * 40);
        assertEquals(1, count(a, Material.NETHERITE_SWORD) + count(b, Material.NETHERITE_SWORD), "nothing is lost");
    }

    private void click(PlayerMock p, String label) {
        Inventory inv = p.getOpenInventory().getTopInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            if (name(inv.getItem(i)).contains(label)) {
                p.simulateInventoryClick(p.getOpenInventory(), ClickType.LEFT, i);
                return;
            }
        }
        fail("no item named " + label);
    }

    @Test
    void previewShowsChancesAndNeverRawPlaceholders() {
        PlayerMock a = join("Alice");
        a.performCommand("loot preview pile");
        settle();
        assertInstanceOf(PreviewMenu.class, a.getOpenInventory().getTopInventory().getHolder());
        Inventory inv = a.getOpenInventory().getTopInventory();
        boolean sawChance = false;
        for (ItemStack item : inv.getContents()) {
            if (item != null && item.getItemMeta() != null && item.getItemMeta().lore() != null) {
                String lore = item.getItemMeta().lore().stream().map(TextFormatter::plain).reduce("", String::concat);
                sawChance |= lore.contains("100.00%");
            }
        }
        assertTrue(sawChance);
        a.performCommand("loot");
        settle();
        assertTrue(name(a.getOpenInventory().getTopInventory().getItem(10)).contains("pile")
                || java.util.stream.IntStream.range(0, 54).anyMatch(i -> name(a.getOpenInventory().getTopInventory().getItem(i)).contains("pile")));
    }

    @Test
    void simulateCommandPrintsObservedRatesAndIsStaffOnly() {
        PlayerMock op = join("Admin");
        op.setOp(true);
        PlayerMock p = join("Alice");
        p.performCommand("loot simulate one-coal 500");
        assertFalse(drain(p).contains("Rolled"), "players cannot simulate");
        op.performCommand("loot simulate one-coal 500");
        String out = drain(op);
        assertTrue(out.contains("Rolled one-coal 500 times"), out);
        assertTrue(out.contains("coal: 500 times (100.00% of rolls)"), out);
    }

    @Test
    void giveCommandRollsIntoThePlayersHandsAndIsLogged() {
        PlayerMock op = join("Admin");
        op.setOp(true);
        PlayerMock a = join("Alice");
        op.performCommand("loot give Alice one-coal");
        assertEquals(1, count(a, Material.COAL));
        op.performCommand("loot give Alice nope");
        assertTrue(drain(op).contains("no loot table called nope"));
    }

    @Test
    void otherPluginsRegisterTablesInCode() {
        var entry = new LootEntry("x", 1, 0, Range.ONE, new dev.nexus.core.reward.RewardBundle(List.of(new ItemStack(Material.STICK)), 0, 0, 0,
                List.of(), List.of(), List.of(), List.of(), List.of()), null, Conditions.NONE);
        var table = new LootTable("from-code", Range.ONE, 0, List.of(), List.of(entry), Map.of(), dev.nexus.loot.distribution.DistributionMode.PERSONAL);
        assertTrue(loot.registerTable(table));
        assertFalse(loot.registerTable(table));
        PlayerMock a = join("Alice");
        assertEquals(List.of("x"), loot.roll("from-code", loot.context(a)).entries());
        assertTrue(core.capabilities().has("loot.roll"));
    }

    @Test
    void pityCountersSurviveAReconnect() throws Exception {
        PlayerMock a = join("Alice");
        UUID id = a.getUniqueId();
        loot.pity().forPlayer(id).set("t", "rare", 7);
        a.disconnect();
        assertTrue(core.database().awaitQueued(5000));
        Thread.sleep(300);
        PlayerMock back = new PlayerMock(server, "Alice", id);
        server.addPlayer(back);
        int loaded = 0;
        for (int i = 0; i < 100 && loaded != 7; i++) {
            Thread.sleep(30);
            server.getScheduler().performTicks(1);
            loaded = loot.pity().forPlayer(id).misses("t", "rare");
        }
        assertEquals(7, loaded, "the counter was written when she left and read when she came back");
    }
}
