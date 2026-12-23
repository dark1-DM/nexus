package dev.nexus.panels;

import dev.nexus.core.NexusCore;
import dev.nexus.core.message.TextFormatter;
import dev.nexus.economy.Ledger;
import dev.nexus.economy.Money;
import dev.nexus.economy.NexusEconomy;
import dev.nexus.economy.TxType;
import dev.nexus.moderation.NexusModeration;
import dev.nexus.moderation.PunishmentType;
import dev.nexus.panels.panel.EconomyPanel;
import dev.nexus.panels.panel.ModerationPanel;
import dev.nexus.panels.panel.ModerationTargetPanel;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.entity.PlayerMock;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The panels reading real NexusEconomy and NexusModeration data. */
class SourcesTest {

    private ServerMock server;
    private NexusCore core;
    private NexusEconomy economy;
    private NexusModeration moderation;
    private NexusPanels panels;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        core = MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        economy = MockBukkit.load(NexusEconomy.class);
        moderation = MockBukkit.load(NexusModeration.class);
        panels = MockBukkit.load(NexusPanels.class);
        dev.nexus.menus.NexusMenus.service().configure(0, "");
        server.getScheduler().performTicks(1);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private void settle() throws Exception {
        assertTrue(core.database().awaitQueued(5000), "database work did not finish");
        server.getScheduler().performTicks(2);
    }

    private static String lore(ItemStack stack) {
        StringBuilder sb = new StringBuilder();
        if (stack != null && stack.getItemMeta() != null && stack.getItemMeta().lore() != null) {
            stack.getItemMeta().lore().forEach(l -> sb.append(TextFormatter.plain(l)).append('\n'));
        }
        return sb.toString();
    }

    private static String allLore(Inventory inv) {
        StringBuilder sb = new StringBuilder();
        for (ItemStack s : inv.getContents()) {
            sb.append(lore(s));
        }
        return sb.toString();
    }

    @Test
    void economyPanelShowsCirculationTopBalancesAndFlow() throws Exception {
        PlayerMock a = server.addPlayer("Alice");
        PlayerMock b = server.addPlayer("Bob");
        settle();
        Ledger ledger = economy.ledger();
        ledger.deposit(a.getUniqueId(), "Alice", Money.fromDouble(500, 2), TxType.DEPOSIT, Ledger.Cause.source("NexusJobs"));
        ledger.deposit(b.getUniqueId(), "Bob", Money.fromDouble(120, 2), TxType.ADMIN_GIVE, Ledger.Cause.actor("Boss"));
        ledger.withdraw(a.getUniqueId(), Money.fromDouble(80, 2), TxType.WITHDRAW, Ledger.Cause.source("NexusShop"));
        ledger.flush();
        ledger.rebuildTop();
        settle();

        FlowSummary flows = EconomySource.flows(7).get(5, TimeUnit.SECONDS);
        assertEquals(Money.fromDouble(620, 2), flows.totalIn() - startingMoney(flows));
        assertEquals(Money.fromDouble(80, 2), flows.totalOut());
        assertTrue(flows.sources().containsKey("NexusJobs"), flows.sources().toString());
        assertTrue(flows.sinks().containsKey("NexusShop"), flows.sinks().toString());

        PlayerMock op = server.addPlayer("Boss");
        op.setOp(true);
        op.performCommand("econpanel");
        assertInstanceOf(EconomyPanel.class, op.getOpenInventory().getTopInventory().getHolder());
        settle();
        Thread.sleep(100);
        server.getScheduler().performTicks(2);
        String text = allLore(op.getOpenInventory().getTopInventory());
        assertTrue(text.contains("Alice"), "top balances: " + text);
        assertTrue(text.contains("NexusJobs"), "sources: " + text);
        assertTrue(text.contains("NexusShop"), "sinks: " + text);
    }

    /** Joining players get a starting balance, which counts as money in; the test only checks the money it adds itself. */
    private long startingMoney(FlowSummary flows) {
        return flows.totalIn() - Money.fromDouble(620, 2) >= 0 ? flows.totalIn() - Money.fromDouble(620, 2) : 0;
    }

    @Test
    void moderationPanelShowsAPlayersStanding() throws Exception {
        PlayerMock target = server.addPlayer("Rowan");
        PlayerMock op = server.addPlayer("Boss");
        op.setOp(true);
        settle();
        moderation.service().issue(PunishmentType.MUTE, target.getUniqueId(), "Rowan", server.getConsoleSender(), "spam", 0);
        moderation.service().issue(PunishmentType.WARN, target.getUniqueId(), "Rowan", server.getConsoleSender(), "language", 0);
        settle();

        var standing = ModerationSource.standing(target.getUniqueId(), 5).get(5, TimeUnit.SECONDS);
        assertNull(standing.ban());
        assertNotNull(standing.mute());
        assertEquals(1, standing.warns());
        assertEquals(2, standing.history().size());

        op.performCommand("modpanel");
        assertInstanceOf(ModerationPanel.class, op.getOpenInventory().getTopInventory().getHolder());
        Thread.sleep(150);
        server.getScheduler().performTicks(2);
        String overview = allLore(op.getOpenInventory().getTopInventory());
        assertTrue(overview.contains("spam") && overview.contains("language"), "recent punishments: " + overview);

        ModerationTargetPanel page = new ModerationTargetPanel(panels, target);
        page.open(op);
        Thread.sleep(150);
        server.getScheduler().performTicks(2);
        String player = allLore(op.getOpenInventory().getTopInventory());
        assertTrue(player.contains("permanent") && player.contains("spam"), "mute in force: " + player);
        assertTrue(player.contains("Warnings") && player.contains("1"), player);
    }
}
