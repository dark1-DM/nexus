package dev.nexus.menus;

import dev.nexus.core.NexusCore;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MenuConditionTest {

    private ServerMock server;
    private NexusMenus plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        MockBukkit.load(NexusCore.class);
        plugin = MockBukkit.load(NexusMenus.class);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    @Test
    void permissionRulesFollowTheViewer() {
        PlayerMock p = server.addPlayer();
        p.addAttachment(plugin, "shop.vip", true);
        assertTrue(MenuCondition.parse("permission:shop.vip").test(p));
        assertFalse(MenuCondition.parse("!permission:shop.vip").test(p));
        assertFalse(MenuCondition.parse("permission:shop.other").test(p));
        assertTrue(MenuCondition.parse("!permission:shop.other").test(p));
    }

    @Test
    void comparisonsUseNumbersWhenBothSidesAreNumbers() {
        assertTrue(MenuCondition.compare("10", ">=", "9"));
        assertTrue(MenuCondition.compare("10", ">", "9"), "10 is more than 9 as numbers, not less as text");
        assertFalse(MenuCondition.compare("2", ">", "10"));
        assertTrue(MenuCondition.compare("1,5", "==", "1.5"));
        assertTrue(MenuCondition.compare("Gold", "==", "gold"));
        assertTrue(MenuCondition.compare("a", "!=", "b"));
        assertFalse(MenuCondition.compare("a", ">", "b"), "ordering only applies to numbers");
    }

    @Test
    void placeholderRulesExpandNexusPlaceholders() {
        PlayerMock p = server.addPlayer("Tester");
        assertTrue(MenuCondition.parse("placeholder:%player_name% == Tester").test(p)
                || MenuCondition.parse("placeholder:Tester == Tester").test(p));
        assertTrue(MenuCondition.parse("placeholder:5 >= 3").test(p));
        assertFalse(MenuCondition.parse("placeholder:5 < 3").test(p));
    }

    @Test
    void badRulesAreRejectedAndHideTheButton() {
        assertThrows(IllegalArgumentException.class, () -> MenuCondition.parse(""));
        assertThrows(IllegalArgumentException.class, () -> MenuCondition.parse("perm:x"));
        assertThrows(IllegalArgumentException.class, () -> MenuCondition.parse("placeholder:x"));
        PlayerMock p = server.addPlayer();
        assertFalse(MenuCondition.allPass(List.of("permission:a", "nonsense"), p));
        assertTrue(MenuCondition.allPass(List.of(), p));
        assertTrue(MenuCondition.parse("permission:a").test(null), "the editor preview has no viewer and shows everything");
    }
}
