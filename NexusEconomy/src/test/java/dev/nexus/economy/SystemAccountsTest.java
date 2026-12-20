package dev.nexus.economy;

import dev.nexus.core.NexusCore;
import dev.nexus.core.ledger.LedgerService.Leg;
import dev.nexus.core.ledger.SystemAccounts;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The system accounts of Bank, Contracts, Towns and Duels must start empty and must never be emptied again on a later start. */
class SystemAccountsTest {

    private ServerMock server;
    private NexusEconomy plugin;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        server.addSimpleWorld("world");
        MockBukkit.load(NexusCore.class);
        MockBukkit.load(dev.nexus.menus.NexusMenus.class);
        plugin = MockBukkit.load(NexusEconomy.class);
        server.getScheduler().performTicks(1);
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private double balance(UUID account) {
        return plugin.nexus().economy().getBalance(Bukkit.getOfflinePlayer(account));
    }

    @Test
    void aNewAccountDoesNotKeepTheStartingBalance() throws Exception {
        UUID account = UUID.nameUUIDFromBytes("test-escrow".getBytes());
        assertTrue(SystemAccounts.provision(plugin.nexus(), account, "test", "escrow-provisioned", "test escrow"));
        assertEquals(0.0, balance(account), 0.001, "the starting balance of 100 must be gone");
    }

    @Test
    void aSecondStartLeavesHeldMoneyAlone() throws Exception {
        UUID account = UUID.nameUUIDFromBytes("test-vault".getBytes());
        assertTrue(SystemAccounts.provision(plugin.nexus(), account, "test", "vault-provisioned", "test vault"));
        assertTrue(plugin.nexus().ledger().apply(null, "test deposit", List.of(new Leg(account, 50.0))).ok());
        plugin.nexus().ledger().sync();
        assertTrue(SystemAccounts.provision(plugin.nexus(), account, "test", "vault-provisioned", "test vault"));
        assertEquals(50.0, balance(account), 0.001, "money held on the account survives the next start");
    }
}
