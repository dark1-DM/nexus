package dev.nexus.bosses;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BossDefinitionTest {

    private static YamlConfiguration yaml(String text) {
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.loadFromString(text);
        } catch (Exception e) {
            fail(e);
        }
        return y;
    }

    @Test
    void shippedBossesParseWithoutProblems() throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        try (var in = getClass().getResourceAsStream("/bosses.yml")) {
            y.loadFromString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        List<String> errors = new ArrayList<>();
        var root = y.getConfigurationSection("bosses");
        assertEquals(2, root.getKeys(false).size());
        for (String key : root.getKeys(false)) {
            BossDefinition d = BossDefinition.from(key, root.getConfigurationSection(key), errors);
            assertNotNull(d, key);
            assertFalse(d.phases().isEmpty());
            assertTrue(d.phases().stream().allMatch(p -> p.abilities().stream().allMatch(a -> a.type() != null)));
        }
        assertEquals(List.of(), errors);
    }

    @Test
    void ordersAndKeysOfTheShippedWorldBoss() throws Exception {
        YamlConfiguration y = new YamlConfiguration();
        try (var in = getClass().getResourceAsStream("/bosses.yml")) {
            y.loadFromString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
        }
        BossDefinition d = BossDefinition.from("grave_warden", y.getConfigurationSection("bosses.grave_warden"), new ArrayList<>());
        assertEquals(3, d.phases().size());
        assertEquals(100.0, d.phases().get(0).healthPercent());
        assertEquals(65.0, d.phases().get(1).healthPercent());
        assertEquals(1, d.adds().size());
        assertEquals("boss-grave_warden", d.mob().id());
        assertEquals("boss-grave_warden-bone_servant", d.adds().get("bone_servant").id());
        assertTrue(d.mob().lootTable().isBlank());
        assertEquals(120, d.spawn().respawnMinutes());
        assertEquals(1.5, d.enrageScale());
    }

    @Test
    void aLootTableOnTheMobIsDroppedWithAWarning() {
        List<String> errors = new ArrayList<>();
        BossDefinition d = BossDefinition.from("b", yaml("mob: { type: ZOMBIE, loot-table: junk }\n"), errors);
        assertNotNull(d);
        assertTrue(d.mob().lootTable().isBlank());
        assertTrue(errors.stream().anyMatch(e -> e.contains("loot-table")));
    }

    @Test
    void badInputIsReportedNotThrown() {
        List<String> errors = new ArrayList<>();
        assertNull(BossDefinition.from("Bad Id!", yaml("mob: { type: ZOMBIE }"), errors));
        assertNull(BossDefinition.from("nomob", yaml("display: x"), errors));
        assertNull(BossDefinition.from("badtype", yaml("mob: { type: NOT_A_MOB }"), errors));
        BossDefinition d = BossDefinition.from("ok", yaml("""
                mob: { type: ZOMBIE }
                phases:
                  - { name: A, health: 100, abilities: [ { type: teleport-shuffle } , { type: slam, every: 0, radius: -3 } ] }
                rewards:
                  tiers: [ { ranks: "0", table: t } ]
                """), errors);
        assertNotNull(d);
        assertEquals(1, d.phases().get(0).abilities().size());
        assertEquals(1, d.phases().get(0).abilities().get(0).everySeconds(), "every is raised to 1");
        assertEquals(1.0, d.phases().get(0).abilities().get(0).radius(), "radius is raised to 1");
        assertTrue(errors.stream().anyMatch(e -> e.contains("teleport-shuffle")));
        assertTrue(errors.stream().anyMatch(e -> e.contains("reward tier")));
        assertTrue(d.rewards().tiers().isEmpty());
        assertEquals(5, errors.size(), errors.toString());
    }

    @Test
    void aBossWithoutPhasesGetsOnePlainPhase() {
        BossDefinition d = BossDefinition.from("plain", yaml("mob: { type: ZOMBIE }"), new ArrayList<>());
        assertEquals(1, d.phases().size());
        assertTrue(d.phases().get(0).abilities().isEmpty());
    }

    @Test
    void mobIdsStayWithinTheNexusMobsLimit() {
        assertTrue(BossDefinition.mobId("a".repeat(20), "x".repeat(12)).length() <= 32);
        assertEquals("boss-crypt", BossDefinition.mobId("crypt", null));
    }
}
