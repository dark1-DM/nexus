package dev.nexus.menus;

import dev.nexus.core.NexusCore;
import net.kyori.adventure.text.Component;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The back button of a menu that a panel sent the player to, and its absence when the player typed the command. */
class PanelTrailTest {

    private ServerMock server;
    private Plugin panelOwner;
    private Plugin other;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        MockBukkit.load(NexusCore.class);
        MockBukkit.load(NexusMenus.class);
        panelOwner = MockBukkit.createMockPlugin("PanelOwner");
        other = MockBukkit.createMockPlugin("Other");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static final class Plain extends Menu {
        Plain(Plugin owner) {
            super(owner, Component.text("Plain"), 3);
        }

        @Override
        protected void render() {
        }
    }

    @Test
    void menuOpenedAfterAPanelReturnsToThePanel() {
        PlayerMock player = server.addPlayer();
        Menu panel = new Plain(panelOwner);
        Menu target = new Plain(other);
        PanelTrail.mark(player, panel);
        target.open(player);
        assertSame(panel, target.parent());
    }

    @Test
    void menuOpenedWithoutAPanelHasNoParent() {
        PlayerMock player = server.addPlayer();
        Menu target = new Plain(other);
        target.open(player);
        assertNull(target.parent());
    }

    @Test
    void theTrailIsUsedOnce() {
        PlayerMock player = server.addPlayer();
        Menu panel = new Plain(panelOwner);
        PanelTrail.mark(player, panel);
        new Plain(other).open(player);
        Menu second = new Plain(other);
        second.open(player);
        assertNull(second.parent());
    }

    @Test
    void menusOfThePanelsOwnPluginAreLeftAlone() {
        PlayerMock player = server.addPlayer();
        Menu panel = new Plain(panelOwner);
        PanelTrail.mark(player, panel);
        Menu sibling = new Plain(panelOwner);
        sibling.open(player);
        assertNull(sibling.parent());
        // and the trail is still there for the plugin the command belongs to
        Menu target = new Plain(other);
        target.open(player);
        assertSame(panel, target.parent());
    }

    @Test
    void anExplicitParentIsKept() {
        PlayerMock player = server.addPlayer();
        Menu panel = new Plain(panelOwner);
        Menu explicit = new Plain(other);
        PanelTrail.mark(player, panel);
        Menu target = new Plain(other).parent(explicit);
        target.open(player);
        assertSame(explicit, target.parent());
    }

    @Test
    void clearForgetsThePlayer() {
        PlayerMock player = server.addPlayer();
        PanelTrail.mark(player, new Plain(panelOwner));
        PanelTrail.clear(player);
        Menu target = new Plain(other);
        target.open(player);
        assertFalse(target.hasParent());
    }

    /** A menu whose layout fills the bottom row with buttons, so it has no free slot. */
    private static final class Full extends Menu {
        Full(Plugin owner) {
            super(owner, Component.text("Full"), 2);
        }

        @Override
        protected void render() {
            for (int slot = 9; slot < 18; slot++) {
                set(slot, new org.bukkit.inventory.ItemStack(org.bukkit.Material.DIAMOND), click -> { });
            }
        }
    }

    @Test
    void aMenuWithAParentButNoBackButtonGetsOneInTheBottomRow() {
        PlayerMock player = server.addPlayer();
        Menu panel = new Plain(panelOwner);
        Menu target = new Plain(other).parent(panel);
        target.open(player);
        MenuItem back = target.itemAt(target.size() - 9);
        assertTrue(back != null && back.action() != null, "back button in the first slot of the bottom row");
        assertEquals(org.bukkit.Material.ARROW, back.item().getType());
    }

    @Test
    void aMenuWithoutAParentGetsNoBackButton() {
        PlayerMock player = server.addPlayer();
        Menu target = new Plain(other);
        target.open(player);
        assertNull(target.itemAt(target.size() - 9));
    }

    @Test
    void aFullBottomRowIsLeftAlone() {
        PlayerMock player = server.addPlayer();
        Menu target = new Full(other).parent(new Plain(panelOwner));
        target.open(player);
        for (int slot = 9; slot < 18; slot++) {
            assertEquals(org.bukkit.Material.DIAMOND, target.itemAt(slot).item().getType());
        }
    }
}
