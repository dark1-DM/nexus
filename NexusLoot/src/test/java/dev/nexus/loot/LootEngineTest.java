package dev.nexus.loot;

import dev.nexus.core.reward.RewardBundle;
import dev.nexus.loot.distribution.DistributionMode;
import dev.nexus.loot.distribution.Distributor;
import dev.nexus.loot.distribution.LootPool;
import dev.nexus.loot.distribution.NeedGreed;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

/** The maths of NexusLoot without a plugin: weights, luck, pity, nesting caps, conditions and sharing. */
class LootEngineTest {

    @BeforeEach
    void up() {
        MockBukkit.mock();
    }

    @AfterEach
    void down() {
        MockBukkit.unmock();
    }

    private static Map<String, LootTable> tables(String yaml) {
        YamlConfiguration c = new YamlConfiguration();
        try {
            c.loadFromString(yaml);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        return TableLoader.load(c.getConfigurationSection("tables"), Logger.getLogger("test"));
    }

    private static LootEngine engine(Map<String, LootTable> t) {
        return new LootEngine(t::get, 4, 20, 200);
    }

    private static final String BASIC = """
            tables:
              basic:
                rolls: 1
                entries:
                  a: { weight: 50, reward: { items: [ { material: COAL } ] } }
                  b: { weight: 30, reward: { items: [ { material: IRON_INGOT } ] } }
                  c: { weight: 15, reward: { items: [ { material: GOLD_INGOT } ] } }
                  d: { weight: 5,  reward: { items: [ { material: DIAMOND } ] } }
            """;

    @Test
    void observedRatesMatchTheWeights() {
        var t = tables(BASIC);
        LootEngine e = engine(t);
        Random r = new Random(42);
        Map<String, Integer> counts = new HashMap<>();
        int n = 100_000;
        for (int i = 0; i < n; i++) {
            e.roll(t.get("basic"), LootContext.plain("world", 0), r, LootEngine.Pity.NONE).entries().forEach(id -> counts.merge(id, 1, Integer::sum));
        }
        double[] expected = {50, 30, 15, 5};
        String[] ids = {"a", "b", "c", "d"};
        double chi = 0;
        for (int i = 0; i < 4; i++) {
            double exp = n * expected[i] / 100.0;
            chi += Math.pow(counts.getOrDefault(ids[i], 0) - exp, 2) / exp;
        }
        // 3 degrees of freedom: the chance of exceeding 16.27 by luck alone is 0.1 percent
        assertTrue(chi < 16.27, "chi-square " + chi + " counts " + counts);
    }

    @Test
    void luckShiftsWeightTowardsLuckEntries() {
        var t = tables("""
                tables:
                  t:
                    rolls: 1
                    entries:
                      junk: { weight: 90, luck-weight: -10, reward: { items: [ { material: STICK } ] } }
                      gem:  { weight: 10, luck-weight: 10,  reward: { items: [ { material: EMERALD } ] } }
                """);
        var chances0 = LootEngine.chances(t.get("t"), LootContext.plain("world", 0));
        var chances5 = LootEngine.chances(t.get("t"), LootContext.plain("world", 5));
        assertEquals(10.0, chances0.get(1).getValue(), 0.001);
        assertEquals(60.0, chances5.get(1).getValue(), 0.001, "weights become 40 and 60");
        var chances9 = LootEngine.chances(t.get("t"), LootContext.plain("world", 20));
        assertEquals(0.0, chances9.get(0).getValue(), 0.001, "a weight never goes below zero");
    }

    @Test
    void bonusRollsFollowLuck() {
        var t = tables("""
                tables:
                  t:
                    rolls: 1
                    bonus-rolls-per-luck: 1
                    entries:
                      x: { weight: 1, reward: { items: [ { material: STICK } ] } }
                """);
        LootEngine e = engine(t);
        Random r = new Random(1);
        assertEquals(1, e.roll(t.get("t"), LootContext.plain("w", 0), r, LootEngine.Pity.NONE).entries().size());
        assertEquals(4, e.roll(t.get("t"), LootContext.plain("w", 3), r, LootEngine.Pity.NONE).entries().size());
        int total = 0;
        for (int i = 0; i < 2000; i++) {
            total += e.roll(t.get("t"), LootContext.plain("w", 0.5), r, LootEngine.Pity.NONE).entries().size();
        }
        assertEquals(1.5, total / 2000.0, 0.1, "a half point of luck is a 50% chance of one extra pick");
    }

    @Test
    void guaranteedEntriesAlwaysDrop() {
        var t = tables("""
                tables:
                  t:
                    rolls: 1
                    guaranteed:
                      bread: { reward: { items: [ { material: BREAD } ] } }
                    entries:
                      x: { weight: 1, reward: { items: [ { material: STICK } ] } }
                """);
        for (int i = 0; i < 50; i++) {
            var r = engine(t).roll(t.get("t"), LootContext.plain("w", 0), new Random(i), LootEngine.Pity.NONE);
            assertTrue(r.entries().contains("bread"));
        }
    }

    @Test
    void countScalesItemsAndMoney() {
        var t = tables("""
                tables:
                  t:
                    rolls: 1
                    entries:
                      pile: { weight: 1, count: 5-5, reward: { money: 10, items: [ { material: COAL, amount: 2 } ] } }
                """);
        var r = engine(t).roll(t.get("t"), LootContext.plain("w", 0), new Random(1), LootEngine.Pity.NONE);
        assertEquals(50.0, r.bundle().money());
        assertEquals(10, r.bundle().items().get(0).getAmount());
    }

    @Test
    void conditionsFilterEntries() {
        var t = tables("""
                tables:
                  t:
                    rolls: 1
                    entries:
                      nether: { weight: 1, conditions: { worlds: [world_nether] }, reward: { items: [ { material: QUARTZ } ] } }
                      night:  { weight: 1, conditions: { time: night }, reward: { items: [ { material: BONE } ] } }
                      winter: { weight: 1, conditions: { seasons: [winter] }, reward: { items: [ { material: SNOWBALL } ] } }
                      party:  { weight: 1, conditions: { min-party: 3 }, reward: { items: [ { material: CAKE } ] } }
                      plains: { weight: 1, conditions: { biomes: [plains] }, reward: { items: [ { material: WHEAT } ] } }
                """);
        LootTable table = t.get("t");
        var day = new LootContext(null, "world", "minecraft:plains", 6000, null, 1, 0, java.util.Set.of());
        assertEquals(List.of("plains"), LootEngine.chances(table, day).stream().map(e -> e.getKey().id()).toList());
        var night = new LootContext(null, "world", "minecraft:desert", 15000, "winter", 3, 0, java.util.Set.of());
        assertEquals(List.of("night", "winter", "party"), LootEngine.chances(table, night).stream().map(e -> e.getKey().id()).toList());
        var nether = new LootContext(null, "world_nether", "minecraft:nether_wastes", 6000, null, 1, 0, java.util.Set.of());
        assertEquals(List.of("nether"), LootEngine.chances(table, nether).stream().map(e -> e.getKey().id()).toList());
    }

    @Test
    void nestingIsCappedSoRecursionCannotRunAway() {
        var t = tables("""
                tables:
                  a:
                    rolls: 1
                    entries:
                      loop: { weight: 1, table: b }
                  b:
                    rolls: 1
                    entries:
                      loop: { weight: 1, table: a }
                  self:
                    rolls: 1
                    entries:
                      me: { weight: 1, count: 3, table: self }
                """);
        LootEngine e = new LootEngine(t::get, 4, 20, 200);
        var r = e.roll(t.get("a"), LootContext.plain("w", 0), new Random(1), LootEngine.Pity.NONE);
        assertEquals(4, r.entries().size(), "four levels deep, then it stops");
        var s = e.roll(t.get("self"), LootContext.plain("w", 0), new Random(1), LootEngine.Pity.NONE);
        assertTrue(s.entries().size() <= 200, "a branching table is held to the entry cap, got " + s.entries().size());
    }

    @Test
    void nestedTablesAreRolled() {
        var t = tables("""
                tables:
                  outer:
                    rolls: 1
                    entries:
                      inner: { weight: 1, table: gems }
                  gems:
                    rolls: 2
                    entries:
                      ruby: { weight: 1, reward: { items: [ { material: EMERALD } ] } }
                """);
        var r = engine(t).roll(t.get("outer"), LootContext.plain("w", 0), new Random(1), LootEngine.Pity.NONE);
        assertEquals(List.of("inner", "ruby", "ruby"), r.entries());
        assertEquals(2, r.bundle().items().size());
    }

    @Test
    void pityForcesTheEntryAfterEnoughMisses() {
        var t = tables("""
                tables:
                  t:
                    rolls: 1
                    entries:
                      common: { weight: 1000000, reward: { items: [ { material: COAL } ] } }
                      rare:   { weight: 1, reward: { items: [ { material: NETHERITE_INGOT } ] } }
                    pity:
                      rare: 5
                """);
        Map<String, Integer> store = new HashMap<>();
        LootEngine.Pity pity = new LootEngine.Pity() {
            public int misses(String table, String entry) {
                return store.getOrDefault(table + "/" + entry, 0);
            }

            public void set(String table, String entry, int misses) {
                store.put(table + "/" + entry, misses);
            }
        };
        LootEngine e = engine(t);
        Random r = new Random(7);
        int sinceRare = 0;
        int longest = 0;
        for (int i = 0; i < 200; i++) {
            var res = e.roll(t.get("t"), LootContext.plain("w", 0), r, pity);
            if (res.entries().contains("rare")) {
                longest = Math.max(longest, sinceRare);
                sinceRare = 0;
            } else {
                sinceRare++;
            }
        }
        assertEquals(5, longest, "never more than 5 picks without the pity entry");
    }

    @Test
    void badConfigIsSkippedNotThrown() {
        var t = tables("""
                tables:
                  Bad Id: { rolls: 1 }
                  ok:
                    rolls: 1
                    entries:
                      neg: { weight: -5, reward: { items: [ { material: COAL } ] } }
                      fine: { weight: 1, reward: { items: [ { material: COAL } ] } }
                    pity:
                      missing: 3
                """);
        assertFalse(t.containsKey("Bad Id"));
        assertEquals(1, t.get("ok").entries().size());
        assertTrue(t.get("ok").pity().isEmpty());
    }

    @Test
    void distributionModeParsesLeniently() {
        assertEquals(DistributionMode.NEED_GREED, DistributionMode.parse("need-greed", DistributionMode.PERSONAL));
        assertEquals(DistributionMode.PERSONAL, DistributionMode.parse("nonsense", DistributionMode.PERSONAL));
    }

    // ------------------------------------------------------------------ sharing

    private static RewardBundle items(Material... mats) {
        return new RewardBundle(java.util.Arrays.stream(mats).map(ItemStack::new).toList(), 90, 0, 30,
                List.of("say once"), List.of(), List.of(), List.of(), List.of());
    }

    @Test
    void roundRobinHandsItemsInTurnAndRemembersWhereItStopped() {
        List<UUID> p = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var first = Distributor.roundRobin(items(Material.COAL, Material.IRON_INGOT, Material.GOLD_INGOT, Material.DIAMOND), p, 0);
        assertEquals(2, first.shares().get(p.get(0)).items().size());
        assertEquals(1, first.shares().get(p.get(1)).items().size());
        assertEquals(1, first.nextIndex());
        var second = Distributor.roundRobin(items(Material.EMERALD), p, first.nextIndex());
        assertEquals(1, second.shares().get(p.get(1)).items().size(), "the next item goes to the player after the last one");
        assertEquals(30.0, first.shares().get(p.get(2)).money(), 0.001, "money is split equally");
        long commands = first.shares().values().stream().mapToLong(b -> b.commands().size()).sum();
        assertEquals(1, commands, "commands run once");
    }

    @Test
    void damageRankedGivesTheFirstItemToTheTopDamager() {
        UUID top = UUID.randomUUID();
        UUID mid = UUID.randomUUID();
        UUID low = UUID.randomUUID();
        var shares = Distributor.damageRanked(items(Material.DIAMOND, Material.GOLD_INGOT, Material.COAL, Material.STICK),
                Map.of(low, 5.0, top, 100.0, mid, 40.0));
        assertEquals(Material.DIAMOND, shares.get(top).items().get(0).getType());
        assertEquals(Material.GOLD_INGOT, shares.get(mid).items().get(0).getType());
        assertEquals(Material.COAL, shares.get(low).items().get(0).getType());
        assertEquals(2, shares.get(top).items().size(), "the fourth item cycles back to the top");
    }

    @Test
    void poolItemGoesToExactlyOnePlayerUnderContention() throws Exception {
        UUID[] players = new UUID[8];
        for (int i = 0; i < players.length; i++) {
            players[i] = UUID.randomUUID();
        }
        LootPool pool = new LootPool(List.of(new ItemStack(Material.DIAMOND)), java.util.Set.of(players), Long.MAX_VALUE);
        ExecutorService ex = Executors.newFixedThreadPool(8);
        AtomicInteger winners = new AtomicInteger();
        List<Future<?>> fs = new java.util.ArrayList<>();
        for (UUID p : players) {
            fs.add(ex.submit(() -> {
                if (pool.take(p, 0, 0L) != null) {
                    winners.incrementAndGet();
                }
            }));
        }
        for (Future<?> f : fs) {
            f.get();
        }
        ex.shutdown();
        assertEquals(1, winners.get());
        assertTrue(pool.empty());
        assertNull(pool.take(UUID.randomUUID(), 0, 0L), "strangers cannot take");
    }

    @Test
    void poolRefusesOutsidersAndExpiredTakes() {
        UUID in = UUID.randomUUID();
        LootPool pool = new LootPool(List.of(new ItemStack(Material.DIAMOND), new ItemStack(Material.COAL)), java.util.Set.of(in), 1000);
        assertNull(pool.take(UUID.randomUUID(), 0, 0));
        assertNull(pool.take(in, 0, 2000), "expired");
        assertNotNull(pool.take(in, 1, 500));
        assertEquals(1, pool.remaining().size());
    }

    @Test
    void needBeatsGreedAndEveryonePassingGivesNoWinner() {
        UUID a = UUID.randomUUID();
        UUID b = UUID.randomUUID();
        UUID c = UUID.randomUUID();
        NeedGreed v = new NeedGreed(List.of(a, b, c));
        assertTrue(v.vote(a, NeedGreed.Choice.GREED));
        assertTrue(v.vote(b, NeedGreed.Choice.NEED));
        assertFalse(v.vote(b, NeedGreed.Choice.GREED), "one vote each");
        assertFalse(v.complete());
        assertTrue(v.vote(c, NeedGreed.Choice.PASS));
        assertTrue(v.complete());
        for (int seed = 0; seed < 30; seed++) {
            // a is higher on greed in some seeds, but b needs
            assertEquals(b, v.resolve(new Random(seed)).orElseThrow().winner());
        }
        NeedGreed none = new NeedGreed(List.of(a, b));
        none.vote(a, NeedGreed.Choice.PASS);
        assertTrue(none.resolve(new Random(1)).isEmpty(), "b did not vote and counts as a pass");
        assertFalse(none.vote(UUID.randomUUID(), NeedGreed.Choice.NEED), "outsiders cannot vote");
    }

    @Test
    void rangeParsesNumbersAndRanges() {
        assertEquals(new Range(2, 5), Range.parse("2-5", Range.ONE));
        assertEquals(new Range(3, 3), Range.parse(3, Range.ONE));
        assertEquals(new Range(1, 4), Range.parse("4-1", Range.ONE));
        assertEquals(Range.ONE, Range.parse("lots", Range.ONE));
    }
}
