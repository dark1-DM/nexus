package dev.nexus.core;

import dev.nexus.core.progress.KeyFilter;
import dev.nexus.core.progress.ProgressSource;
import dev.nexus.core.reward.LevelRewards;
import org.bukkit.configuration.file.YamlConfiguration;
import dev.nexus.core.util.Formula;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FormulaAndFilterTest {

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void formulaFollowsPrecedenceAndFunctions() {
        Set<String> vars = Set.of("level");
        assertEquals(100 + 25 * Math.pow(3, 1.5), Formula.parse("100 + 25 * (level - 1) ^ 1.5", vars).eval("level", 4), 1e-9);
        assertEquals(2 + 3 * 4, Formula.parse("2 + 3 * 4", vars).eval(Map.of()), 1e-9);
        assertEquals(Math.pow(2, 9), Formula.parse("2 ^ 3 ^ 2", vars).eval(Map.of()), 1e-9); // right-associative
        assertEquals(-4, Formula.parse("-level", vars).eval("level", 4), 1e-9);
        assertEquals(7, Formula.parse("max(3, min(level, 7))", vars).eval("level", 12), 1e-9);
        assertEquals(3, Formula.parse("floor(sqrt(level))", vars).eval("level", 15), 1e-9);
        assertEquals(0, Formula.parse("1 / (level - 1)", vars).eval("level", 1), 1e-9); // infinity becomes 0
    }

    @Test
    void badFormulasAreRefusedWithAReason() {
        Set<String> vars = Set.of("level");
        assertThrows(IllegalArgumentException.class, () -> Formula.parse("level +", vars));
        assertThrows(IllegalArgumentException.class, () -> Formula.parse("(level", vars));
        assertThrows(IllegalArgumentException.class, () -> Formula.parse("money * 2", vars));
        assertThrows(IllegalArgumentException.class, () -> Formula.parse("exec(1)", vars));
        assertThrows(IllegalArgumentException.class, () -> Formula.parse("level; 1", vars));
        assertThrows(IllegalArgumentException.class, () -> Formula.parse("min(1)", vars));
        Formula f = Formula.parseOr("level +", "level * 2", vars, Logger.getAnonymousLogger(), "test");
        assertEquals(10, f.eval("level", 5), 1e-9);
    }

    @Test
    void keyFilterMatchesNamesWildcardsAndGroups() {
        Logger log = Logger.getAnonymousLogger();
        KeyFilter ores = KeyFilter.parse(List.of("*_ORE", "ancient_debris"), log, "test");
        assertTrue(ores.matches("DEEPSLATE_DIAMOND_ORE"));
        assertTrue(ores.matches("ANCIENT_DEBRIS"));
        assertFalse(ores.matches("STONE"));
        assertTrue(KeyFilter.parse(List.of(), log, "test").matches("ANYTHING"));
        assertTrue(KeyFilter.parse(List.of("*"), log, "test").matches("STONE"));
        KeyFilter food = KeyFilter.parse(List.of("@edible"), log, "test");
        assertTrue(food.matches("BREAD"));
        assertFalse(food.matches("STONE"));
        KeyFilter mobs = KeyFilter.parse(List.of("ZOMBIE", "*SKELETON"), log, "test");
        assertTrue(mobs.matches("zombie"));
        assertTrue(mobs.matches("WITHER_SKELETON"));
        assertFalse(mobs.matches("ZOMBIE_VILLAGER"));
    }

    @Test
    void progressSourcesParseAndMatch() {
        Logger log = Logger.getAnonymousLogger();
        ProgressSource ore = ProgressSource.parse(Map.of("type", "block_break", "targets", List.of("*_ORE"), "xp", 5, "money", 1.5),
                List.of("xp", "money"), List.of(), log, "t");
        assertEquals(1.5, ore.value("money"), 1e-9);
        assertEquals(1, ore.matches("BLOCK_BREAK", "IRON_ORE", 3, false));
        assertEquals(0, ore.matches("BLOCK_BREAK", "IRON_ORE", 1, true)); // placed blocks pay nothing by default
        assertEquals(0, ore.matches("BLOCK_PLACE", "IRON_ORE", 1, false));
        ProgressSource craft = ProgressSource.parse(Map.of("type", "CRAFT", "money", 2), List.of("xp", "money"), List.of(), log, "t");
        assertEquals(4, craft.matches("CRAFT", "BREAD", 4, false));
        assertEquals(null, ProgressSource.parse(Map.of("type", "NOPE", "xp", 1), List.of("xp"), List.of(), log, "t"));
        assertEquals(null, ProgressSource.parse(Map.of("type", "CRAFT", "xp", 0), List.of("xp"), List.of(), log, "t"));
        assertTrue(ProgressSource.parse(Map.of("type", "EXPLORE", "xp", 1), List.of("xp"), List.of("EXPLORE"), log, "t") != null);
    }

    @Test
    void levelRewardsCombineExactAndEvery() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("r.10.money", 100);
        y.set("r.10.display", List.of("ten"));
        y.set("r.every-5.money", 5);
        y.set("r.every-5.display", List.of("five"));
        y.set("r.bad.money", 1);
        LevelRewards r = LevelRewards.parse(y.getConfigurationSection("r"), Logger.getAnonymousLogger(), "t");
        assertEquals(List.of("ten", "five"), r.display(10));
        assertEquals(List.of("five"), r.display(15));
        assertTrue(r.at(7).isEmpty());
        assertFalse(r.isEmpty());
    }
}
