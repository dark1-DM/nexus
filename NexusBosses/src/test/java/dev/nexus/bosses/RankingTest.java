package dev.nexus.bosses;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RankingTest {

    private static BossDefinition boss(String extra) {
        String yaml = """
                mob: { type: ZOMBIE, health: 100 }
                anti-leech: { min-damage: 40, min-share: 0.05, min-presence-seconds: 20, active-window-seconds: 120 }
                rewards:
                  tiers: [ { ranks: "1", table: top }, { ranks: "2-3", table: high } ]
                  participation: common
                  party-share: true
                """ + extra;
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.loadFromString(yaml);
        } catch (Exception e) {
            fail(e);
        }
        List<String> errors = new ArrayList<>();
        BossDefinition d = BossDefinition.from("test", y, errors);
        assertNotNull(d, errors.toString());
        return d;
    }

    private final UUID a = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private final UUID b = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private final UUID c = UUID.fromString("00000000-0000-0000-0000-00000000000c");
    private final UUID d = UUID.fromString("00000000-0000-0000-0000-00000000000d");
    private final Map<UUID, String> names = Map.of(a, "A", b, "B", c, "C", d, "D");

    private List<Ranking.Entry> run(BossDefinition def, Map<UUID, Double> dmg, Map<UUID, Integer> presence, Map<UUID, Integer> ago, Map<UUID, UUID> parties, Set<UUID> present) {
        return Ranking.build(def, dmg, presence, ago, parties, names, present);
    }

    private static Map<UUID, Integer> same(int value, UUID... ids) {
        Map<UUID, Integer> m = new HashMap<>();
        for (UUID id : ids) {
            m.put(id, value);
        }
        return m;
    }

    @Test
    void ranksByDamageAndPicksTheTierTable() {
        var out = run(boss(""), Map.of(a, 100.0, b, 300.0, c, 200.0, d, 150.0), same(60, a, b, c, d), same(5, a, b, c, d), Map.of(), Set.of(a, b, c, d));
        assertEquals(List.of(b, c, d, a), out.stream().map(Ranking.Entry::player).toList());
        assertEquals(List.of("top", "high", "high", "common"), out.stream().map(Ranking.Entry::table).toList());
        assertEquals(List.of(1, 2, 3, 4), out.stream().map(Ranking.Entry::rank).toList());
    }

    @Test
    void refusesTooLittleDamageShareAndPresence() {
        var out = run(boss(""), Map.of(a, 500.0, b, 30.0, c, 20.0, d, 450.0), Map.of(a, 60, b, 60, c, 60, d, 5), same(5, a, b, c, d), Map.of(), Set.of(a, b, c, d));
        Map<UUID, Ranking.Reason> why = new HashMap<>();
        out.forEach(e -> why.put(e.player(), e.reason()));
        assertEquals(Ranking.Reason.OK, why.get(a));
        assertEquals(Ranking.Reason.TOO_LITTLE_DAMAGE, why.get(b));
        assertEquals(Ranking.Reason.TOO_LITTLE_DAMAGE, why.get(c));
        assertEquals(Ranking.Reason.TOO_LITTLE_PRESENCE, why.get(d));
        assertFalse(out.stream().filter(e -> e.player().equals(d)).findFirst().orElseThrow().rewarded());
    }

    @Test
    void shareOfTotalDamageIsChecked() {
        BossDefinition def = boss("");
        var out = run(def, Map.of(a, 5000.0, b, 100.0), same(60, a, b), same(1, a, b), Map.of(), Set.of(a, b));
        assertEquals(Ranking.Reason.TOO_LITTLE_SHARE, out.stream().filter(e -> e.player().equals(b)).findFirst().orElseThrow().reason());
    }

    @Test
    void aPlayerWhoStoppedHittingLongAgoIsInactive() {
        var out = run(boss(""), Map.of(a, 100.0, b, 100.0), same(60, a, b), Map.of(a, 10, b, 400), Map.of(), Set.of(a, b));
        assertEquals(Ranking.Reason.OK, out.stream().filter(e -> e.player().equals(a)).findFirst().orElseThrow().reason());
        assertEquals(Ranking.Reason.INACTIVE, out.stream().filter(e -> e.player().equals(b)).findFirst().orElseThrow().reason());
    }

    @Test
    void ranksAreContiguousAfterRefusals() {
        var out = run(boss(""), Map.of(a, 100.0, b, 10.0, c, 80.0), same(60, a, b, c), same(1, a, b, c), Map.of(), Set.of(a, b, c));
        assertEquals(List.of(1, 2), out.stream().filter(Ranking.Entry::rewarded).map(Ranking.Entry::rank).toList());
    }

    @Test
    void partyMembersWhoWerePresentShareWithoutARank() {
        UUID party = UUID.randomUUID();
        // c never hit the boss but stood in the arena as part of a's party; d is in the arena but in no party
        var out = run(boss(""), Map.of(a, 200.0), Map.of(a, 60, c, 60, d, 60), Map.of(a, 1), Map.of(a, party, c, party), Set.of(a, c, d));
        var shared = out.stream().filter(e -> e.player().equals(c)).findFirst().orElseThrow();
        assertEquals(Ranking.Reason.SHARED, shared.reason());
        assertEquals(0, shared.rank());
        assertEquals("common", shared.table());
        assertTrue(shared.rewarded());
        assertTrue(out.stream().noneMatch(e -> e.player().equals(d)), "players outside any party who did no damage are not listed");
    }

    @Test
    void partySharingNeedsPresenceTimeAndCanBeSwitchedOff() {
        UUID party = UUID.randomUUID();
        var short1 = run(boss(""), Map.of(a, 200.0), Map.of(a, 60, c, 3), Map.of(a, 1), Map.of(a, party, c, party), Set.of(a, c));
        assertFalse(short1.stream().filter(e -> e.player().equals(c)).findFirst().orElseThrow().rewarded());
        BossDefinition off = boss("").rewards().partyShare() ? BossDefinition.from("x", yaml("rewards:\n  participation: common\n  party-share: false\n"), new ArrayList<>()) : null;
        var out = run(off, Map.of(a, 200.0), Map.of(a, 60, c, 60), Map.of(a, 1), Map.of(a, party, c, party), Set.of(a, c));
        assertFalse(out.stream().filter(e -> e.player().equals(c)).findFirst().orElseThrow().rewarded());
    }

    private static YamlConfiguration yaml(String text) {
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.loadFromString("mob: { type: ZOMBIE }\n" + text);
        } catch (Exception e) {
            fail(e);
        }
        return y;
    }

    @Test
    void tierSyntax() {
        assertTrue(BossDefinition.tier("1", "t").covers(1));
        assertFalse(BossDefinition.tier("1", "t").covers(2));
        assertTrue(BossDefinition.tier("4+", "t").covers(99));
        assertTrue(BossDefinition.tier(" 2 - 3 ", "t").covers(3));
        assertNull(BossDefinition.tier("3-2", "t"));
        assertNull(BossDefinition.tier("x", "t"));
        assertNull(BossDefinition.tier("1", ""));
    }

    @Test
    void tableForFallsBackToParticipation() {
        BossDefinition def = boss("");
        assertEquals("top", def.rewards().tableFor(1));
        assertEquals("high", def.rewards().tableFor(3));
        assertEquals("common", def.rewards().tableFor(4));
        assertEquals("common", def.rewards().tableFor(0));
    }

    @Test
    void ledgerRoundTripsAndSkipsDamagedEntries() {
        Map<UUID, Double> dmg = new HashMap<>(Map.of(a, 12.5, b, 3.0));
        Map<UUID, Long> pres = new HashMap<>(Map.of(a, 61_000L, c, 4_000L));
        String text = BossFight.encode(dmg, pres);
        Map<UUID, Double> d2 = new HashMap<>();
        Map<UUID, Long> p2 = new HashMap<>();
        BossFight.decode(text + ";broken;not-a-uuid:1:2", d2, p2);
        assertEquals(12.5, d2.get(a), 0.001);
        assertEquals(61_000L, p2.get(a));
        assertEquals(4_000L, p2.get(c));
        assertEquals(0.0, d2.get(c), 0.001);
        assertEquals(3, d2.size());
    }
}
