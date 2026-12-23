package dev.nexus.panels;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.menus.Menu;
import dev.nexus.panels.panel.HealthPanel;
import dev.nexus.panels.panel.IndexPanel;
import dev.nexus.panels.panel.ProfilePanel;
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

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The panels with only NexusCore and NexusMenus running: every other plugin counts as not installed. */
class PanelsTest {

    private ServerMock server;
    private NexusPanels plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusPanels.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private static Object openMenu(PlayerMock p) {
        Inventory top = p.getOpenInventory().getTopInventory();
        return top == null ? null : top.getHolder();
    }

    private static String text(Component c) {
        return TextFormatter.plain(c);
    }

    private static String drain(PlayerMock p) {
        StringBuilder sb = new StringBuilder();
        Component c;
        while ((c = p.nextComponentMessage()) != null) {
            sb.append(text(c)).append('\n');
        }
        return sb.toString();
    }

    private static List<String> names(Inventory inv) {
        List<String> out = new ArrayList<>();
        for (ItemStack s : inv.getContents()) {
            if (s != null && s.getType() != Material.AIR && s.getItemMeta() != null && s.getItemMeta().hasDisplayName()) {
                out.add(text(s.getItemMeta().displayName()).trim());
            }
        }
        return out;
    }

    private static String lore(ItemStack stack) {
        StringBuilder sb = new StringBuilder();
        if (stack != null && stack.getItemMeta() != null && stack.getItemMeta().lore() != null) {
            stack.getItemMeta().lore().forEach(l -> sb.append(text(l)).append('\n'));
        }
        return sb.toString();
    }

    private static int slotOf(Inventory inv, String name) {
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack s = inv.getItem(i);
            if (s != null && s.getItemMeta() != null && s.getItemMeta().hasDisplayName() && text(s.getItemMeta().displayName()).trim().equals(name)) {
                return i;
            }
        }
        return -1;
    }

    @Test
    void everyPanelInTheMenuFileBuilds() {
        for (String id : plugin.menus().getKeys("menus")) {
            assertFalse(plugin.menus().getStringList("menus." + id + ".layout").isEmpty(), id + " has no layout");
        }
        assertEquals(7, plugin.menus().getKeys("menus").size());
        for (NexusPanels.Kind kind : NexusPanels.Kind.values()) {
            assertNotNull(plugin.menus().getSection("tabs." + kind.id), "no tab for " + kind.id);
        }
    }

    @Test
    void menuFileHasNoRepeatedKeysAndEveryLayoutCharacterIsDefined() throws Exception {
        org.yaml.snakeyaml.LoaderOptions options = new org.yaml.snakeyaml.LoaderOptions();
        options.setAllowDuplicateKeys(false);
        java.util.Map<String, Object> root;
        try (var in = NexusPanels.class.getResourceAsStream("/menus.yml")) {
            root = new org.yaml.snakeyaml.Yaml(options).load(in);
        }
        @SuppressWarnings("unchecked")
        java.util.Map<String, java.util.Map<String, Object>> menus = (java.util.Map<String, java.util.Map<String, Object>>) root.get("menus");
        for (var entry : menus.entrySet()) {
            @SuppressWarnings("unchecked")
            java.util.Map<String, Object> items = (java.util.Map<String, Object>) entry.getValue().get("items");
            @SuppressWarnings("unchecked")
            List<String> layout = (List<String>) entry.getValue().get("layout");
            for (String row : layout) {
                assertEquals(9, row.length(), entry.getKey() + " row " + row);
                for (char c : row.toCharArray()) {
                    assertTrue(items.containsKey(String.valueOf(c)), entry.getKey() + " uses '" + c + "' without defining it");
                }
            }
        }
    }

    @Test
    void playersOpenTheirProfileAndGreyOutPluginsThatAreMissing() {
        PlayerMock p = server.addPlayer("Mia");
        p.performCommand("mystats");
        Menu menu = assertInstanceOf(ProfilePanel.class, p.getOpenInventory().getTopInventory().getHolder());
        Inventory inv = p.getOpenInventory().getTopInventory();
        assertTrue(text(menu.title()).contains("Mia"));
        int bank = slotOf(inv, "Bank");
        assertEquals(-1, bank, "a missing plugin's button is replaced");
        assertTrue(names(inv).contains("NexusBank"), "and says which plugin it needs: " + names(inv));
        assertTrue(lore(inv.getItem(slotOf(inv, "Wallet") < 0 ? 0 : slotOf(inv, "Wallet"))).isEmpty() || slotOf(inv, "Wallet") >= 0);
    }

    @Test
    void staffPanelsNeedStaffPermissionAndTheirPlugin() {
        PlayerMock p = server.addPlayer("Mia");
        p.performCommand("modpanel");
        assertFalse(openMenu(p) instanceof Menu, "no permission, no panel");
        assertFalse(drain(p).isBlank(), "the player is told no");
        PlayerMock op = server.addPlayer("Boss");
        op.setOp(true);
        op.performCommand("modpanel");
        String told = drain(op);
        assertTrue(told.contains("NexusModeration"), "staff are told what is missing: [" + told + "]");
    }

    @Test
    void healthPanelShowsFiguresEvenWithoutOtherPlugins() {
        PlayerMock op = server.addPlayer("Boss");
        op.setOp(true);
        op.performCommand("healthpanel");
        HealthPanel panel = assertInstanceOf(HealthPanel.class, op.getOpenInventory().getTopInventory().getHolder());
        Inventory inv = op.getOpenInventory().getTopInventory();
        assertTrue(names(inv).containsAll(List.of("Tick rate", "Memory", "Players", "NexusPluginManager")), names(inv).toString());
        String memory = lore(inv.getItem(slotOf(inv, "Memory")));
        assertTrue(memory.contains("MB"), memory);
        assertTrue(text(panel.title()).contains("Server health"));
    }

    @Test
    void indexHidesStaffPanelsFromPlayers() {
        PlayerMock p = server.addPlayer("Mia");
        p.performCommand("panels");
        assertInstanceOf(IndexPanel.class, p.getOpenInventory().getTopInventory().getHolder());
        List<String> shown = names(p.getOpenInventory().getTopInventory());
        assertTrue(shown.contains("My stats"));
        assertFalse(shown.contains("Moderation"));
        assertFalse(shown.contains("Server health"));
        PlayerMock op = server.addPlayer("Boss");
        op.setOp(true);
        op.performCommand("panels");
        assertTrue(names(op.getOpenInventory().getTopInventory()).containsAll(List.of("My stats", "Moderation", "Economy overview", "Server health")));
    }

    @Test
    void clickingAPanelOpensItWithTheIndexAsBackTarget() {
        PlayerMock op = server.addPlayer("Boss");
        op.setOp(true);
        op.performCommand("panels");
        Inventory inv = op.getOpenInventory().getTopInventory();
        Menu index = (Menu) inv.getHolder();
        op.simulateInventoryClick(op.getOpenInventory(), ClickType.LEFT, slotOf(inv, "Server health"));
        Menu health = assertInstanceOf(HealthPanel.class, op.getOpenInventory().getTopInventory().getHolder());
        assertEquals(index, health.parent());
    }

    @Test
    void adminDashboardGetsTilesForTheStaffPanels() {
        var sections = plugin.nexus().adminSections().visibleTo(opPlayer());
        List<String> ids = sections.stream().map(s -> s.id()).toList();
        assertTrue(ids.containsAll(List.of("moderation", "economy-overview", "server-health")), ids.toString());
        assertTrue(plugin.nexus().adminSections().visibleTo(server.addPlayer("Mia")).stream().noneMatch(s -> s.owner().equals("NexusPanels")));
    }

    private PlayerMock opPlayer() {
        PlayerMock op = server.addPlayer("Boss");
        op.setOp(true);
        return op;
    }

    @Test
    void anotherPlayersProfileIsReadOnlyAndNeedsItsPermission() {
        PlayerMock p = server.addPlayer("Mia");
        server.addPlayer("Noor");
        p.performCommand("mystats Noor");
        assertTrue(drain(p).contains("can't open"));
        PlayerMock op = opPlayer();
        op.performCommand("mystats Noor");
        ProfilePanel panel = assertInstanceOf(ProfilePanel.class, op.getOpenInventory().getTopInventory().getHolder());
        assertTrue(text(panel.title()).contains("Noor"));
        server.getScheduler().performTicks(1);
        assertFalse(names(op.getOpenInventory().getTopInventory()).contains("My stats"), "no tab row on someone else's page");
    }
}
